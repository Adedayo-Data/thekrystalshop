package com.kiosq.concurrency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.kiosq.admin.dto.MarkPaidResponse;
import com.kiosq.admin.service.PayoutService;
import com.kiosq.auth.AdminPrincipal;
import com.kiosq.auth.SellerPrincipal;
import com.kiosq.common.Actor;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.ledger.service.LedgerService;
import com.kiosq.order.dto.BuyerActionResponse;
import com.kiosq.order.dto.DeliverRequest;
import com.kiosq.order.dto.ReportIssueRequest;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import com.kiosq.order.repository.OrderRepository;
import com.kiosq.order.service.BuyerActionService;
import com.kiosq.order.service.DeliveryPinOutcome;
import com.kiosq.order.service.DeliveryPinService;
import com.kiosq.order.service.OrderStateMachine;
import com.kiosq.order.service.TokenService;
import com.kiosq.order.service.TransitionDetails;
import com.kiosq.payment.client.FlutterwaveProperties;
import com.kiosq.payment.client.InitiatePaymentRequest;
import com.kiosq.payment.client.InitiatePaymentResponse;
import com.kiosq.payment.client.StubFlutterwaveClient;
import com.kiosq.payment.client.VerifyResult;
import com.kiosq.payment.service.ConfirmOutcome;
import com.kiosq.payment.service.PaymentConfirmationService;
import com.kiosq.payment.service.PaymentInitiationService;
import com.kiosq.payment.service.WebhookService;
import com.kiosq.security.crypto.PinService;
import com.kiosq.support.AbstractPostgresIT;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Concurrency tests against real PostgreSQL row locks. Needs Docker (Testcontainers).
 *
 * <p>Each test starts several threads behind one latch, so they hit the service layer at the same moment, and then
 * checks the committed database rows.
 *
 * <p>Validates: Requirements 3.7, 6.7, 7.7, 9.10, 10.7, 11.9, 12.8, 17.7
 */
class ConcurrencyIT extends AbstractPostgresIT {

    private static final long PRICE_KOBO = 500_000L;

    /** Stub client whose initiation returns a link for any reference, after a short pause to widen the race. */
    static class CheckoutStub extends StubFlutterwaveClient {
        final AtomicInteger initiations = new AtomicInteger();

        @Override
        public InitiatePaymentResponse initiatePayment(InitiatePaymentRequest request) {
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            initiations.incrementAndGet();
            return new InitiatePaymentResponse("https://checkout.test/" + request.paymentReference());
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ConcurrencyConfig {
        @Bean
        @Primary
        StubFlutterwaveClient concurrencyFlutterwaveClient() {
            return new CheckoutStub();
        }
    }

    @Autowired StubFlutterwaveClient flutterwave;
    @Autowired OrderRepository orderRepository;
    @Autowired OrderStateMachine stateMachine;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired PaymentConfirmationService confirmationService;
    @Autowired PaymentInitiationService initiationService;
    @Autowired WebhookService webhookService;
    @Autowired FlutterwaveProperties flutterwaveProperties;
    @Autowired DeliveryPinService deliveryPinService;
    @Autowired BuyerActionService buyerActionService;
    @Autowired PayoutService payoutService;
    @Autowired PinService pinService;
    @Autowired TokenService tokenService;
    @Autowired LedgerService ledgerService;

    private UUID sellerId;
    private UUID productId;
    private UUID adminId;

    @BeforeEach
    void seedParties() {
        flutterwave.reset();
        sellerId = UUID.randomUUID();
        jdbc().update("INSERT INTO sellers (id, email, password_hash, display_name) VALUES (?, ?, 'h', 'Seller')",
                sellerId, sellerId + "@example.com");
        productId = UUID.randomUUID();
        jdbc().update("INSERT INTO products (id, seller_id, name, asking_price_kobo, floor_price_kobo) "
                + "VALUES (?, ?, 'Item', ?, 300000)", productId, sellerId, PRICE_KOBO);
        adminId = UUID.randomUUID();
        jdbc().update("INSERT INTO admins (id, email, password_hash) VALUES (?, ?, 'h')",
                adminId, adminId + "@example.com");
    }

    @AfterEach
    void removeStubState() {
        flutterwave.reset();
        jdbc().execute("DROP TRIGGER IF EXISTS inject_audit_failure ON audit_entries");
        jdbc().execute("DROP TRIGGER IF EXISTS inject_ledger_failure ON ledger_entries");
        jdbc().execute("DROP FUNCTION IF EXISTS inject_failure()");
    }

    // ---------------------------------------------------------------- helpers

    private JdbcTemplate jdbc() {
        return new JdbcTemplate(dataSource);
    }

    private long count(String sql, Object... args) {
        Long n = jdbc().queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    private String stateOf(UUID orderId) {
        return jdbc().queryForObject("SELECT state FROM orders WHERE id = ?", String.class, orderId);
    }

    private record Seed(UUID orderId, String token, String reference) {}

    /** Inserts a CREATED order. The reference is set only when {@code withReference} is true. */
    private Seed insertCreatedOrder(boolean withReference) {
        UUID id = UUID.randomUUID();
        TokenService.IssuedToken issued = tokenService.issue();
        String reference = withReference ? "KQ-" + UUID.randomUUID() : null;
        jdbc().update("INSERT INTO orders (id, product_id, seller_id, state, item_price_kobo, buyer_fee_kobo, "
                + "seller_fee_kobo, total_kobo, buyer_name, buyer_phone, delivery_address, access_token_hash, "
                + "payment_reference, expires_at) VALUES (?, ?, ?, 'CREATED', ?, 0, 0, ?, 'Buyer', "
                + "'08000000000', 'Lagos', ?, ?, ?)",
                id, productId, sellerId, PRICE_KOBO, PRICE_KOBO, issued.hash(), reference,
                Timestamp.from(clock.instant().plus(Duration.ofMinutes(30))));
        return new Seed(id, issued.token(), reference);
    }

    /** A real PAID order (PIN and PAYMENT_RECEIVED row come from the confirmation service). */
    private Seed insertPaidOrder() {
        Seed seed = insertCreatedOrder(true);
        flutterwave.respondWith(seed.reference(), new VerifyResult("successful", PRICE_KOBO, "NGN", seed.reference()));
        ConfirmOutcome outcome = confirmationService.confirm(seed.reference(), PaymentConfirmationService.Source.ORDER_PAGE);
        assertThat(outcome).isInstanceOf(ConfirmOutcome.Confirmed.class);
        return seed;
    }

    /** Moves a paid order to a later state by direct SQL (test set-up only). The ledger already holds the money. */
    private void forceState(UUID orderId, String state) {
        Instant now = clock.instant();
        jdbc().update("UPDATE orders SET state = ?, delivered_at = ?, inspection_deadline = ?, releasable_at = ? "
                + "WHERE id = ?", state,
                Timestamp.from(now), Timestamp.from(now.plus(Duration.ofHours(24))), Timestamp.from(now), orderId);
    }

    private record Outcome(Object value, Throwable error) {
        boolean ok() {
            return error == null;
        }
    }

    /** Runs all tasks at the same moment and returns each result or exception, in task order. */
    private List<Outcome> race(List<Callable<?>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Outcome>> futures = new ArrayList<>();
        try {
            for (Callable<?> task : tasks) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    try {
                        return new Outcome(task.call(), null);
                    } catch (Throwable t) {
                        return new Outcome(null, t);
                    }
                }));
            }
            assertThat(ready.await(30, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<Outcome> outcomes = new ArrayList<>();
            for (Future<Outcome> f : futures) {
                try {
                    outcomes.add(f.get(90, TimeUnit.SECONDS));
                } catch (ExecutionException e) {
                    throw new AssertionError("Worker failed", e);
                }
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    private static boolean isApi(Outcome o, ErrorCode code) {
        return o.error() instanceof ApiException e && e.getCode() == code;
    }

    private void installFailure(String table, String triggerName, String condition) {
        jdbc().execute("CREATE OR REPLACE FUNCTION inject_failure() RETURNS trigger AS $$ BEGIN "
                + "RAISE EXCEPTION 'injected failure'; END; $$ LANGUAGE plpgsql");
        jdbc().execute("CREATE TRIGGER " + triggerName + " BEFORE INSERT ON " + table
                + " FOR EACH ROW WHEN (" + condition + ") EXECUTE FUNCTION inject_failure()");
    }

    private void assertLedgerReconciles() {
        assertThat(ledgerService.reconcile()).isEmpty();
    }

    // ------------------------------------------------- Requirement 3.7: two transitions

    @Test
    void twoThreadsTransitionOneOrderExactlyOneWinsWithOneAuditRow() throws Exception {
        Seed seed = insertPaidOrder();
        long auditBefore = count("SELECT count(*) FROM audit_entries WHERE order_id = ?", seed.orderId());
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        Callable<Object> dispatch = () -> tx.execute(status -> {
            Order order = orderRepository.findByIdForUpdate(seed.orderId()).orElseThrow();
            // Hold the lock a moment so the second thread is really waiting on it.
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            stateMachine.transition(order, OrderState.DISPATCHED, Actor.seller(sellerId), TransitionDetails.none());
            orderRepository.saveAndFlush(order);
            return order.getState();
        });

        List<Outcome> outcomes = race(List.of(dispatch, dispatch));

        assertThat(outcomes.stream().filter(Outcome::ok).count()).isEqualTo(1);
        assertThat(outcomes.stream().filter(o -> isApi(o, ErrorCode.INVALID_TRANSITION)).count()).isEqualTo(1);
        assertThat(stateOf(seed.orderId())).isEqualTo("DISPATCHED");
        assertThat(count("SELECT count(*) FROM audit_entries WHERE order_id = ? AND from_state = 'PAID' "
                + "AND to_state = 'DISPATCHED'", seed.orderId())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM audit_entries WHERE order_id = ?", seed.orderId()))
                .isEqualTo(auditBefore + 1);
        assertLedgerReconciles();
    }

    // ------------------------------------------- Requirement 3.7: fault injection rolls back

    @Test
    void auditFailureAfterLedgerWriteRollsBackStateAndLedger() {
        Seed seed = insertPaidOrder();
        forceState(seed.orderId(), "RELEASABLE");
        long auditBefore = count("SELECT count(*) FROM audit_entries WHERE order_id = ?", seed.orderId());
        installFailure("audit_entries", "inject_audit_failure", "NEW.order_id = '" + seed.orderId() + "'");

        assertThrows(Exception.class,
                () -> payoutService.markPaid(new AdminPrincipal(adminId), seed.orderId(), "TRF-1"));

        assertThat(stateOf(seed.orderId())).isEqualTo("RELEASABLE");
        assertThat(jdbc().queryForObject("SELECT payout_reference FROM orders WHERE id = ?", String.class,
                seed.orderId())).isNull();
        assertThat(count("SELECT count(*) FROM ledger_entries WHERE order_id = ? AND entry_type = 'PAYOUT'",
                seed.orderId())).isZero();
        assertThat(count("SELECT count(*) FROM audit_entries WHERE order_id = ?", seed.orderId()))
                .isEqualTo(auditBefore);
        assertLedgerReconciles();
    }

    @Test
    void ledgerFailureRollsBackStateAndAudit() {
        Seed seed = insertPaidOrder();
        forceState(seed.orderId(), "RELEASABLE");
        long auditBefore = count("SELECT count(*) FROM audit_entries WHERE order_id = ?", seed.orderId());
        installFailure("ledger_entries", "inject_ledger_failure", "NEW.entry_type = 'PAYOUT'");

        assertThrows(Exception.class,
                () -> payoutService.markPaid(new AdminPrincipal(adminId), seed.orderId(), "TRF-1"));

        assertThat(stateOf(seed.orderId())).isEqualTo("RELEASABLE");
        assertThat(jdbc().queryForObject("SELECT paid_out_by FROM orders WHERE id = ?", UUID.class,
                seed.orderId())).isNull();
        assertThat(count("SELECT count(*) FROM ledger_entries WHERE order_id = ?", seed.orderId())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM audit_entries WHERE order_id = ?", seed.orderId()))
                .isEqualTo(auditBefore);
        assertLedgerReconciles();
    }

    // ------------------------------------------------- Requirement 9.10: ten wrong PINs

    @Test
    void tenParallelWrongPinsEvaluateExactlyFiveAndLockTheOrder() throws Exception {
        Seed seed = insertPaidOrder();
        forceState(seed.orderId(), "DISPATCHED");
        String realPin = pinService.revealToBuyer(orderRepository.findById(seed.orderId()).orElseThrow());
        String wrongPin = realPin.equals("0000") ? "1111" : "0000";
        SellerPrincipal seller = new SellerPrincipal(sellerId);

        List<Callable<?>> tasks = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            tasks.add(() -> deliveryPinService.deliver(seller, seed.orderId(), new DeliverRequest(wrongPin)));
        }
        List<Outcome> outcomes = race(tasks);

        long evaluated = outcomes.stream()
                .filter(o -> o.ok() && o.value() instanceof DeliveryPinOutcome.WrongPin).count();
        long refused = outcomes.stream().filter(o -> isApi(o, ErrorCode.ORDER_LOCKED)).count();
        assertThat(evaluated).isEqualTo(5);
        assertThat(refused).isEqualTo(5);
        assertThat(jdbc().queryForObject("SELECT failed_pin_attempts FROM orders WHERE id = ?", Integer.class,
                seed.orderId())).isEqualTo(5);
        assertThat(jdbc().queryForObject("SELECT pin_locked FROM orders WHERE id = ?", Boolean.class,
                seed.orderId())).isTrue();
        assertThat(stateOf(seed.orderId())).isEqualTo("DISPATCHED");
        assertThat(count("SELECT count(*) FROM audit_entries WHERE order_id = ? AND action = 'PIN_LOCKED'",
                seed.orderId())).isEqualTo(1);
    }

    // ------------------------- Requirements 6.7, 7.7: concurrent webhooks and confirmations

    @Test
    void concurrentWebhooksAndConfirmationsGiveOneLedgerRowAndOnePin() throws Exception {
        Seed seed = insertCreatedOrder(true);
        flutterwave.respondWith(seed.reference(), new VerifyResult("successful", PRICE_KOBO, "NGN", seed.reference()));
        flutterwave.delay(Duration.ofMillis(250));
        String body = "{\"event\":\"charge.completed\",\"data\":{\"tx_ref\":\"" + seed.reference()
                + "\",\"status\":\"successful\"}}";
        String signature = flutterwaveProperties.getWebhookSecretHash();

        List<Callable<?>> tasks = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            tasks.add(() -> {
                webhookService.handle(signature, body);
                return "webhook";
            });
        }
        for (int i = 0; i < 4; i++) {
            tasks.add(() -> confirmationService.confirm(seed.reference(), PaymentConfirmationService.Source.ORDER_PAGE));
        }
        List<Outcome> outcomes = race(tasks);

        outcomes.forEach(o -> assertThat(o.error()).as("no call may fail").isNull());
        long confirmed = outcomes.stream().filter(o -> o.value() instanceof ConfirmOutcome.Confirmed).count();
        assertThat(confirmed).isLessThanOrEqualTo(1);
        assertThat(stateOf(seed.orderId())).isEqualTo("PAID");
        assertThat(count("SELECT count(*) FROM ledger_entries WHERE order_id = ? AND entry_type = 'PAYMENT_RECEIVED'",
                seed.orderId())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM audit_entries WHERE order_id = ? AND to_state = 'PAID'",
                seed.orderId())).isEqualTo(1);

        byte[] pinBefore = jdbc().queryForObject("SELECT pin_ciphertext FROM orders WHERE id = ?", byte[].class,
                seed.orderId());
        assertThat(pinBefore).isNotNull();
        String pin = pinService.revealToBuyer(orderRepository.findById(seed.orderId()).orElseThrow());
        assertThat(pin).matches("[0-9]{4}");

        // A late duplicate changes nothing.
        confirmationService.confirm(seed.reference(), PaymentConfirmationService.Source.WEBHOOK);
        byte[] pinAfter = jdbc().queryForObject("SELECT pin_ciphertext FROM orders WHERE id = ?", byte[].class,
                seed.orderId());
        assertThat(pinAfter).isEqualTo(pinBefore);
        assertThat(count("SELECT count(*) FROM ledger_entries WHERE order_id = ?", seed.orderId())).isEqualTo(1);
        assertLedgerReconciles();
    }

    // ------------------------------------------------ Requirement 17.7: first initiations

    @Test
    void concurrentFirstInitiationsCreateOneReferenceAndOneCall() throws Exception {
        Seed seed = insertCreatedOrder(false);
        CheckoutStub stub = (CheckoutStub) flutterwave;
        int callsBefore = stub.initiations.get();

        List<Callable<?>> tasks = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            tasks.add(() -> initiationService.initiate(seed.orderId(), seed.token()));
        }
        List<Outcome> outcomes = race(tasks);

        outcomes.forEach(o -> assertThat(o.error()).as("no initiation may fail").isNull());
        String reference = jdbc().queryForObject("SELECT payment_reference FROM orders WHERE id = ?", String.class,
                seed.orderId());
        String link = jdbc().queryForObject("SELECT checkout_link FROM orders WHERE id = ?", String.class,
                seed.orderId());
        assertThat(reference).startsWith("KQ-");
        assertThat(link).isEqualTo("https://checkout.test/" + reference);
        assertThat(outcomes.stream().map(o -> ((InitiatePaymentResponse) o.value()).checkoutLink()).distinct())
                .containsExactly(link);
        assertThat(stub.initiations.get() - callsBefore).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM audit_entries WHERE order_id = ? AND action = 'PAYMENT_INITIATED'",
                seed.orderId())).isEqualTo(1);
    }

    // ------------------------------------------- Requirement 10.7: confirm versus report

    @RepeatedTest(3)
    void confirmVersusReportRaceHasExactlyOneWinner() throws Exception {
        Seed seed = insertPaidOrder();
        forceState(seed.orderId(), "DELIVERED");
        ReportIssueRequest report = new ReportIssueRequest("NOT_DELIVERED_OR_DELAYED", "Nothing arrived", List.of());

        List<Outcome> outcomes = race(List.of(
                () -> buyerActionService.confirmDelivery(seed.orderId(), seed.token()),
                () -> buyerActionService.reportIssue(seed.orderId(), seed.token(), report)));

        assertThat(outcomes.stream().filter(Outcome::ok).count()).isEqualTo(1);
        assertThat(outcomes.stream().filter(o -> isApi(o, ErrorCode.INVALID_TRANSITION)).count()).isEqualTo(1);
        BuyerActionResponse winner = (BuyerActionResponse) outcomes.stream().filter(Outcome::ok)
                .findFirst().orElseThrow().value();
        String finalState = stateOf(seed.orderId());
        assertThat(finalState).isEqualTo(winner.state()).isIn("RELEASABLE", "DISPUTED");
        assertThat(count("SELECT count(*) FROM disputes WHERE order_id = ?", seed.orderId()))
                .isEqualTo(finalState.equals("DISPUTED") ? 1 : 0);
        assertThat(count("SELECT count(*) FROM audit_entries WHERE order_id = ? AND from_state = 'DELIVERED'",
                seed.orderId())).isEqualTo(1);
        assertLedgerReconciles();
    }

    // ------------------------------------------------- Requirement 12.8: concurrent mark-paid

    @Test
    void concurrentIdenticalMarkPaidWritesOnePayoutRow() throws Exception {
        Seed seed = insertPaidOrder();
        forceState(seed.orderId(), "RELEASABLE");
        AdminPrincipal admin = new AdminPrincipal(adminId);

        List<Callable<?>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            tasks.add(() -> payoutService.markPaid(admin, seed.orderId(), "TRF-SAME"));
        }
        List<Outcome> outcomes = race(tasks);

        outcomes.forEach(o -> assertThat(o.error()).as("identical repeats are idempotent").isNull());
        assertThat(outcomes.stream().map(o -> ((MarkPaidResponse) o.value()).transferReference()).distinct())
                .containsExactly("TRF-SAME");
        assertThat(stateOf(seed.orderId())).isEqualTo("PAID_OUT");
        assertThat(count("SELECT count(*) FROM ledger_entries WHERE order_id = ? AND entry_type = 'PAYOUT'",
                seed.orderId())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM audit_entries WHERE order_id = ? AND to_state = 'PAID_OUT'",
                seed.orderId())).isEqualTo(1);
        assertLedgerReconciles();
    }

    @Test
    void concurrentMarkPaidWithDifferentReferencesLetsOneWin() throws Exception {
        Seed seed = insertPaidOrder();
        forceState(seed.orderId(), "RELEASABLE");
        AdminPrincipal admin = new AdminPrincipal(adminId);

        List<Callable<?>> tasks = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            String reference = "TRF-" + i;
            tasks.add(() -> payoutService.markPaid(admin, seed.orderId(), reference));
        }
        List<Outcome> outcomes = race(tasks);

        assertThat(outcomes.stream().filter(Outcome::ok).count()).isEqualTo(1);
        assertThat(outcomes.stream().filter(o -> isApi(o, ErrorCode.TRANSFER_REFERENCE_CONFLICT)).count())
                .isEqualTo(4);
        assertThat(count("SELECT count(*) FROM ledger_entries WHERE order_id = ? AND entry_type = 'PAYOUT'",
                seed.orderId())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM audit_entries WHERE order_id = ? AND to_state = 'PAID_OUT'",
                seed.orderId())).isEqualTo(1);
        assertLedgerReconciles();
    }
}
