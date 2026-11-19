package com.kiosq.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import com.kiosq.order.service.TokenService;
import com.kiosq.payment.client.InitiatePaymentRequest;
import com.kiosq.payment.client.InitiatePaymentResponse;
import com.kiosq.payment.client.StubFlutterwaveClient;
import com.kiosq.payment.controller.PaymentInitiationController;
import com.kiosq.support.InMemoryEscrowFakes;
import com.kiosq.support.InMemoryOrderRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Property tests for {@link PaymentInitiationService} using the stub Flutterwave client and in-memory fakes.
 * The EntityManager is a Mockito mock (it only receives the SET LOCAL statements). There is no real transaction,
 * so {@link Fixture#call} emulates the rollback that {@code @Transactional} gives on a runtime exception.
 */
class PaymentInitiationServicePropertyTest {

    private static final String ORIGIN = "https://app.kiosq.test";
    private static final String DOMAIN = "usekiosq.shop";
    private static final Instant NOW = Instant.parse("2026-03-01T10:00:00Z");
    private static final Pattern AMOUNT = Pattern.compile("\"amount\":([0-9]+\\.[0-9]{2})[,}]");

    /** Stub that configures a reply for whatever reference the service generated, then records the call. */
    private static final class AutoStub extends StubFlutterwaveClient {
        private StubFlutterwaveClient.FailureKind failure;

        @Override
        public InitiatePaymentResponse initiatePayment(InitiatePaymentRequest request) {
            if (failure != null) {
                failInitiate(request.paymentReference(), failure);
            } else {
                respondToInitiate(request.paymentReference(), "https://checkout.flw.test/" + request.paymentReference());
            }
            return super.initiatePayment(request);
        }
    }

    private record Spec(long price, long buyerFee, long sellerFee, String name, String phone, String origin) {
        long total() {
            return price + buyerFee;
        }
    }

    private static final class Fixture {
        final InMemoryEscrowFakes fakes = new InMemoryEscrowFakes();
        final InMemoryOrderRepository repo = new InMemoryOrderRepository();
        final AutoStub stub = new AutoStub();
        final TokenService tokens = new TokenService();
        final PaymentInitiationService service;
        final Order order;
        final String token;

        Fixture(Spec spec) {
            fakes.clock.set(NOW);
            EntityManager em = mock(EntityManager.class);
            Query query = mock(Query.class);
            when(em.createNativeQuery(anyString())).thenReturn(query);
            service = new PaymentInitiationService(repo.repository, tokens, fakes.auditService, stub, em,
                    fakes.clock, spec.origin(), DOMAIN);
            TokenService.IssuedToken issued = tokens.issue();
            token = issued.token();
            order = new Order(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), spec.price(),
                    spec.buyerFee(), spec.sellerFee(), spec.total(), spec.name(), spec.phone(), "Lagos",
                    issued.hash(), NOW, NOW.plus(Duration.ofMinutes(30)));
            repo.add(order);
        }

        /** Runs initiate and, like a rolled-back transaction, undoes the writes if it throws. */
        InitiatePaymentResponse call(UUID id, String presentedToken) {
            String ref = order.getPaymentReference();
            String link = order.getCheckoutLink();
            int audits = fakes.auditRows.size();
            try {
                return service.initiate(id, presentedToken);
            } catch (RuntimeException e) {
                setField("paymentReference", ref);
                setField("checkoutLink", link);
                while (fakes.auditRows.size() > audits) {
                    fakes.auditRows.remove(fakes.auditRows.size() - 1);
                }
                throw e;
            }
        }

        void setField(String name, Object value) {
            try {
                Field f = Order.class.getDeclaredField(name);
                f.setAccessible(true);
                f.set(order, value);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }

        String snapshot() {
            return order.getState() + "|" + order.getPaymentReference() + "|" + order.getCheckoutLink() + "|"
                    + order.getTotalKobo() + "|" + order.getItemPriceKobo() + "|" + order.getBuyerFeeKobo() + "|"
                    + order.getSellerFeeKobo() + "|" + order.getExpiresAt() + "|" + fakes.auditRows.size() + "|"
                    + fakes.ledgerRows.size();
        }
    }

    @Provide
    Arbitrary<Spec> specs() {
        return Combinators.combine(
                Arbitraries.longs().between(1_000L, 5_000_000L),
                Arbitraries.longs().between(0L, 100_000L),
                Arbitraries.longs().between(0L, 100_000L),
                Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(30),
                Arbitraries.strings().numeric().ofLength(11),
                Arbitraries.of(ORIGIN, ORIGIN + "/", "https://kiosq.example.com"))
                .as(Spec::new);
    }

    // Feature: order-lifecycle-escrow, Property 28: Initiation request carries only stored values
    // **Validates: Requirements 5.8, 16.13, 16.14, 17.1, 17.2, 17.3, 17.4, 17.15**
    @Property(tries = 1000)
    void requestCarriesOnlyStoredValues(@ForAll("specs") Spec spec) {
        Fixture f = new Fixture(spec);
        InitiatePaymentResponse response = f.call(f.order.getId(), f.token);

        assertThat(f.stub.initiateCalls()).hasSize(1);
        StubFlutterwaveClient.InitiateCall call = f.stub.initiateCalls().get(0);
        InitiatePaymentRequest r = call.request();
        assertThat(r.totalKobo()).isEqualTo(f.order.getTotalKobo());
        assertThat(r.currency()).isEqualTo("NGN");
        assertThat(r.paymentReference()).isEqualTo(f.order.getPaymentReference()).isNotBlank();
        assertThat(r.customerName()).isEqualTo(spec.name());
        assertThat(r.customerPhone()).isEqualTo(spec.phone());
        String expectedOrigin = spec.origin().replaceAll("/+$", "");
        assertThat(r.redirectUrl()).isEqualTo(expectedOrigin + "/orders/" + f.order.getId());
        assertThat(r.redirectUrl()).doesNotContain(f.token);
        assertThat(r.customerEmail()).isEqualTo(CustomerEmailAlias.forOrder(f.order.getId(), DOMAIN));

        Matcher m = AMOUNT.matcher(call.body());
        assertThat(m.find()).as(call.body()).isTrue();
        assertThat(NairaAmount.toKobo(new BigDecimal(m.group(1)))).isEqualTo(spec.total());
        assertThat(call.body()).doesNotContain("payment_options");
        assertThat(response.checkoutLink()).isEqualTo(f.order.getCheckoutLink());
    }

    // Feature: order-lifecycle-escrow, Property 29: Initiation is idempotent for the Payment_Reference
    // **Validates: Requirements 16.15, 17.5, 17.6, 17.7, 17.12**
    @Property(tries = 500)
    void initiationIsIdempotent(@ForAll("specs") Spec spec, @ForAll("repeats") int n) {
        Fixture f = new Fixture(spec);
        String first = f.call(f.order.getId(), f.token).checkoutLink();
        String ref = f.order.getPaymentReference();
        for (int i = 1; i < n; i++) {
            assertThat(f.call(f.order.getId(), f.token).checkoutLink()).isEqualTo(first);
        }
        assertThat(f.order.getPaymentReference()).isEqualTo(ref);
        assertThat(f.stub.initiateCalls()).extracting(c -> c.request().paymentReference()).containsOnly(ref);
        assertThat(f.order.getState()).isEqualTo(OrderState.CREATED);
        assertThat(f.order.getTotalKobo()).isEqualTo(spec.total());
        assertThat(f.fakes.ledgerRows).isEmpty();
        assertThat(f.fakes.auditRows).hasSize(1);
        assertThat(f.fakes.auditRows.get(0).action()).isEqualTo(PaymentInitiationService.ACTION_PAYMENT_INITIATED);
    }

    @Provide
    Arbitrary<Integer> repeats() {
        return Arbitraries.integers().between(1, 10);
    }

    // Feature: order-lifecycle-escrow, Property 30: Failed initiation changes nothing
    // **Validates: Requirements 16.16, 17.8**
    @Property(tries = 500)
    void failedInitiationChangesNothing(@ForAll("specs") Spec spec,
                                        @ForAll StubFlutterwaveClient.FailureKind kind) {
        Fixture f = new Fixture(spec);
        f.stub.failure = kind;
        String before = f.snapshot();

        assertThatThrownBy(() -> f.call(f.order.getId(), f.token))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.PAYMENT_INITIATION_UNAVAILABLE));

        assertThat(f.snapshot()).isEqualTo(before);
        assertThat(f.order.getPaymentReference()).isNull();
        assertThat(f.stub.initiateCalls()).hasSize(1); // no retry inside the request
        assertThat(f.stub.verifyCalls()).isEmpty();
    }

    // Feature: order-lifecycle-escrow, Property 31: Initiation guards block Flutterwave calls
    // **Validates: Requirements 16.16, 17.9, 17.10, 17.11, 17.13, 17.14**
    @Property(tries = 1000)
    void guardsBlockFlutterwaveCalls(@ForAll("specs") Spec spec, @ForAll("guardCases") int guardCase,
                                     @ForAll("states") OrderState otherState,
                                     @ForAll("badTokens") String badToken) {
        Fixture f = new Fixture(spec);
        String presented = f.token;
        ErrorCode expected;
        switch (guardCase) {
            case 0 -> {
                f.setField("state", OrderState.EXPIRED);
                expected = ErrorCode.ORDER_EXPIRED;
            }
            case 1 -> {
                f.fakes.clock.set(NOW.plus(Duration.ofMinutes(30)).plusSeconds(Math.abs(spec.price() % 5)));
                expected = ErrorCode.ORDER_EXPIRED;
            }
            case 2 -> {
                f.setField("state", otherState);
                expected = ErrorCode.INVALID_TRANSITION;
            }
            default -> {
                presented = badToken;
                expected = ErrorCode.FORBIDDEN;
            }
        }
        String before = f.snapshot();
        ErrorCode expectedCode = expected;
        String token = presented;

        assertThatThrownBy(() -> f.call(f.order.getId(), token))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(expectedCode);
                    String json = e.toResponse().toString() + e.getMessage();
                    assertThat(json).doesNotContain(f.order.getAccessTokenHash(), "secret", "floor");
                });
        assertThat(f.stub.initiateCalls()).isEmpty();
        assertThat(f.stub.verifyCalls()).isEmpty();
        assertThat(f.snapshot()).isEqualTo(before);
    }

    @Provide
    Arbitrary<Integer> guardCases() {
        return Arbitraries.integers().between(0, 3);
    }

    @Provide
    Arbitrary<OrderState> states() {
        return Arbitraries.of(OrderState.values()).filter(s -> s != OrderState.CREATED && s != OrderState.EXPIRED);
    }

    @Provide
    Arbitrary<String> badTokens() {
        return Arbitraries.oneOf(Arbitraries.just((String) null), Arbitraries.just(""), Arbitraries.just("   "),
                Arbitraries.strings().alpha().numeric().ofMinLength(1).ofMaxLength(50));
    }

    @Test
    void unknownOrderIdIsForbiddenAndMakesNoCall() {
        Fixture f = new Fixture(new Spec(1000, 0, 0, "Ada", "08031234567", ORIGIN));
        assertThatThrownBy(() -> f.call(UUID.randomUUID(), f.token))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThatThrownBy(() -> f.call(null, f.token))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThat(f.stub.initiateCalls()).isEmpty();
    }

    @Test
    void initiateRunsInOneDefaultRollbackTransaction() throws Exception {
        Transactional tx = PaymentInitiationService.class
                .getMethod("initiate", UUID.class, String.class).getAnnotation(Transactional.class);
        assertThat(tx).isNotNull();
        assertThat(tx.rollbackFor()).isEmpty();
        assertThat(tx.noRollbackFor()).isEmpty();
    }

    // Feature: order-lifecycle-escrow, Property 26: Client-supplied price, fee and state are ignored
    // **Validates: Requirements 2.2, 3.9, 17.4, 17.16**
    @Property(tries = 500)
    void clientSuppliedValuesAreIgnored(@ForAll("specs") Spec spec) throws Exception {
        // The endpoint reads only the path id and the token header: no body, no query parameters.
        Method pay = PaymentInitiationController.class.getMethod("pay", UUID.class, String.class);
        for (Parameter p : pay.getParameters()) {
            assertThat(p.isAnnotationPresent(RequestBody.class)).isFalse();
            assertThat(p.isAnnotationPresent(RequestParam.class)).isFalse();
        }
        assertThat(pay.getParameterCount()).isEqualTo(2);

        // Two identical stored orders give identical values sent to Flutterwave, whatever the client wanted.
        Fixture a = new Fixture(spec);
        a.call(a.order.getId(), a.token);
        InitiatePaymentRequest sent = a.stub.initiateCalls().get(0).request();
        assertThat(sent.totalKobo()).isEqualTo(spec.price() + spec.buyerFee());
        assertThat(sent.currency()).isEqualTo("NGN");
        assertThat(a.order.getState()).isEqualTo(OrderState.CREATED);
        assertThat(a.order.getItemPriceKobo()).isEqualTo(spec.price());
        assertThat(a.order.getBuyerFeeKobo()).isEqualTo(spec.buyerFee());
        assertThat(a.order.getSellerFeeKobo()).isEqualTo(spec.sellerFee());
        assertThat(List.of(sent.customerEmail())).containsExactly(CustomerEmailAlias.forOrder(a.order.getId(), DOMAIN));
    }
}
