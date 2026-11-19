package com.kiosq.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.ledger.entity.LedgerEntryType;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import com.kiosq.payment.client.FlutterwaveProperties;
import com.kiosq.payment.client.StubFlutterwaveClient;
import com.kiosq.payment.client.VerifyResult;
import com.kiosq.security.crypto.PinEncryptionKeyProvider;
import com.kiosq.security.crypto.PinService;
import com.kiosq.support.InMemoryEscrowFakes;
import com.kiosq.support.InMemoryOrderRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** Property tests for {@link PaymentConfirmationService} and {@link WebhookService} using in-memory fakes. */
class PaymentConfirmationWebhookPropertyTest {

    private static final Instant NOW = Instant.parse("2026-03-01T10:00:00Z");
    private static final String SECRET = "whsec-test-hash";
    private static final String REF = "kq-ref-123";

    private record Reported(String status, long amountDelta, String currency, boolean sameReference) {
    }

    private static final class Fixture {
        final InMemoryEscrowFakes fakes = new InMemoryEscrowFakes();
        final InMemoryOrderRepository repo = new InMemoryOrderRepository();
        final StubFlutterwaveClient stub = new StubFlutterwaveClient();
        final PaymentConfirmationService confirmation;
        final WebhookService webhook;
        final Order order;

        Fixture(long total) {
            fakes.clock.set(NOW);
            PinService pins = new PinService(new PinEncryptionKeyProvider(
                    Base64.getEncoder().encodeToString(new byte[32])), null, new NoopTransactionManager());
            confirmation = new PaymentConfirmationService(repo.repository, stub, fakes.stateMachine, pins,
                    fakes.auditService, new NoopTransactionManager());
            FlutterwaveProperties props = new FlutterwaveProperties();
            props.setWebhookSecretHash(SECRET);
            webhook = new WebhookService(props, confirmation, fakes.auditService, new ObjectMapper());
            order = new Order(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), total, 0, 0, total,
                    "Buyer", "08000000000", "Lagos", "hash", NOW, NOW.plus(Duration.ofMinutes(30)));
            order.setPaymentReference(REF);
            repo.add(order);
        }

        String body(String claimedStatus, long claimedAmount) {
            return "{\"event\":\"charge.completed\",\"data\":{\"tx_ref\":\"" + REF + "\",\"status\":\""
                    + claimedStatus + "\",\"amount\":" + claimedAmount + "}}";
        }

        Object[] snapshot() {
            return new Object[] {order.getState(), fakes.ledgerRows.size(), fakes.auditRows.size(),
                    Arrays.toString(order.getPinCiphertext()), Arrays.toString(order.getPinIv()),
                    Arrays.toString(order.getPinTag())};
        }
    }

    @Provide
    Arbitrary<Reported> reports() {
        return Combinators.combine(
                Arbitraries.of("successful", "SUCCESSFUL", "failed", "pending", ""),
                Arbitraries.of(0L, 0L, 0L, 1L, -1L, 100L, -100L),
                Arbitraries.of("NGN", "NGN", "NGN", "USD", "ngn"),
                Arbitraries.of(true, true, true, false))
                .as(Reported::new);
    }

    // Feature: order-lifecycle-escrow, Property 7: Payment is accepted only on an exact verified match
    // **Validates: Requirements 6.1, 6.7, 6.9, 16.5**
    @Property(tries = 500)
    void acceptedOnlyOnExactVerifiedMatch(@ForAll("reports") Reported r,
                                          @ForAll("totals") long total,
                                          @ForAll boolean viaWebhook) {
        Fixture f = new Fixture(total);
        f.stub.respondWith(REF, new VerifyResult(r.status(), total + r.amountDelta(), r.currency(),
                r.sameReference() ? REF : "other-ref"));
        boolean match = "successful".equalsIgnoreCase(r.status()) && r.amountDelta() == 0
                && "NGN".equals(r.currency()) && r.sameReference();

        if (viaWebhook) {
            // The webhook body claims a perfect payment; only verify may decide.
            f.webhook.handle(SECRET, f.body("successful", total));
        } else {
            f.confirmation.confirm(REF, PaymentConfirmationService.Source.ORDER_PAGE);
        }

        if (match) {
            assertThat(f.order.getState()).isEqualTo(OrderState.PAID);
            assertThat(f.order.hasPin()).isTrue();
            assertThat(f.fakes.ledgerRows).hasSize(1);
            assertThat(f.fakes.firstRow(f.order.getId(), LedgerEntryType.PAYMENT_RECEIVED).getAmountKobo())
                    .isEqualTo(total);
        } else {
            assertThat(f.order.getState()).isEqualTo(OrderState.CREATED);
            assertThat(f.order.hasPin()).isFalse();
            assertThat(f.fakes.ledgerRows).isEmpty();
        }
    }

    @Provide
    Arbitrary<Long> totals() {
        return Arbitraries.longs().between(100L, 5_000_000L);
    }

    // Feature: order-lifecycle-escrow, Property 8: Payment confirmation and webhooks are idempotent
    // **Validates: Requirements 6.7, 7.4, 7.7, 16.4**
    @Property(tries = 500)
    void confirmationIsIdempotent(@ForAll("totals") long total,
                                  @ForAll("sources") List<Boolean> viaWebhookPerCall) {
        Fixture f = new Fixture(total);
        f.stub.respondWith(REF, new VerifyResult("successful", total, "NGN", REF));

        apply(f, viaWebhookPerCall.get(0));
        Object[] afterFirst = f.snapshot();
        assertThat(f.order.getState()).isEqualTo(OrderState.PAID);
        assertThat(f.fakes.ledgerRows).hasSize(1);

        for (int i = 1; i < viaWebhookPerCall.size(); i++) {
            apply(f, viaWebhookPerCall.get(i));
        }
        assertThat(f.snapshot()).containsExactly(afterFirst);
    }

    @Provide
    Arbitrary<List<Boolean>> sources() {
        return Arbitraries.of(true, false).list().ofMinSize(1).ofMaxSize(10);
    }

    private static void apply(Fixture f, boolean viaWebhook) {
        if (viaWebhook) {
            f.webhook.handle(SECRET, f.body("successful", f.order.getTotalKobo()));
        } else {
            f.confirmation.confirm(REF, PaymentConfirmationService.Source.ORDER_PAGE);
        }
    }

    // Feature: order-lifecycle-escrow, Property 9: Webhook signature gate
    // **Validates: Requirements 6.11, 7.1, 7.2**
    @Property(tries = 300)
    void badSignatureIsRejectedWithoutVerifyOrWrites(@ForAll("badHeaders") String header,
                                                     @ForAll("totals") long total) {
        Fixture f = new Fixture(total);
        f.stub.respondWith(REF, new VerifyResult("successful", total, "NGN", REF));

        assertThatThrownBy(() -> f.webhook.handle(header, f.body("successful", total)))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.UNAUTHORIZED));

        assertThat(f.stub.verifyCalls()).isEmpty();
        assertThat(f.order.getState()).isEqualTo(OrderState.CREATED);
        assertThat(f.fakes.ledgerRows).isEmpty();
    }

    @Provide
    Arbitrary<String> badHeaders() {
        return Arbitraries.oneOf(
                Arbitraries.just((String) null),
                Arbitraries.just(""),
                Arbitraries.strings().ofMaxLength(30).filter(s -> !s.equals(SECRET)),
                Arbitraries.just(SECRET + "x"),
                Arbitraries.just(SECRET.substring(1)));
    }

    private static final class NoopTransactionManager implements PlatformTransactionManager {
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
        }

        @Override
        public void rollback(TransactionStatus status) {
        }
    }
}
