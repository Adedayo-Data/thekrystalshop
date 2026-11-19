package com.kiosq.order.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.kiosq.admin.service.AdminOrderService;
import com.kiosq.auth.AdminPrincipal;
import com.kiosq.auth.SellerPrincipal;
import com.kiosq.common.Actor;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.order.dto.DeliverRequest;
import com.kiosq.order.dto.DispatchRequest;
import com.kiosq.order.dto.OrderView;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import com.kiosq.security.crypto.PinCrypto;
import com.kiosq.security.crypto.PinEncryptionKeyProvider;
import com.kiosq.security.crypto.PinService;
import com.kiosq.support.InMemoryEscrowFakes;
import com.kiosq.support.InMemoryOrderRepository;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * PIN secrecy, run against in-memory fakes (no Spring, no database).
 */
class PinSecrecyPropertyTest {

    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private static final Pattern UUIDS = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern INSTANTS = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z");

    /** Where the order is in its life, how many wrong PINs the seller tried, and some free text. */
    record Scenario(int stage, int wrongAttempts, long priceKobo, String buyerName, String address) {
    }

    private static final OrderState[] STAGES = {
        OrderState.CREATED, OrderState.PAID, OrderState.DISPATCHED, OrderState.DELIVERED,
        OrderState.RELEASABLE, OrderState.PAID_OUT, OrderState.DISPUTED, OrderState.REFUNDED};

    @Provide
    Arbitrary<Scenario> scenarios() {
        return Combinators.combine(
                Arbitraries.integers().between(0, STAGES.length - 1),
                Arbitraries.integers().between(0, 5),
                // 5 digits or more, so a price can never look like a 4-digit PIN
                Arbitraries.longs().between(10_000L, 5_000_000L),
                Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(30),
                Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(60)).as(Scenario::new);
    }

    // Feature: order-lifecycle-escrow, Property 15: PIN secrecy
    // **Validates: Requirements 9.9, 15.4, 15.5**
    @Property(tries = 200)
    void pinOnlyReachesTheBuyerWithTheMatchingTokenInPaidOrDispatched(@ForAll("scenarios") Scenario s)
            throws Exception {
        InMemoryEscrowFakes fakes = new InMemoryEscrowFakes();
        InMemoryOrderRepository orders = new InMemoryOrderRepository();
        PinService pins = new PinService(
                new PinEncryptionKeyProvider(Base64.getEncoder().encodeToString(new byte[32])), null, null);
        TokenService tokens = new TokenService();
        SellerOrderService dispatcher = new SellerOrderService(orders.repository, fakes.stateMachine);
        DeliveryPinService delivery = new DeliveryPinService(
                orders.repository, fakes.stateMachine, pins, fakes.auditService);
        AdminOrderService adminService = new AdminOrderService(
                orders.repository, pins, fakes.auditService, fakes.clock);

        UUID orderId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        TokenService.IssuedToken token = tokens.issue();
        Order order = new Order(orderId, UUID.randomUUID(), sellerId, s.priceKobo(), 0, 0, s.priceKobo(),
                s.buyerName(), "08012345678", s.address(), token.hash(),
                fakes.clock.instant(), fakes.clock.instant().plusSeconds(1800));
        PinCrypto.Sealed sealed = pins.generateAndEncrypt(orderId);
        order.storeEncryptedPin(sealed.ciphertext(), sealed.iv(), sealed.tag());
        orders.add(order);

        String pin = pins.revealToBuyer(order);
        List<String> everythingNonBuyer = new ArrayList<>();
        SellerPrincipal seller = new SellerPrincipal(sellerId);

        OrderState target = STAGES[s.stage()];
        if (target != OrderState.CREATED) {
            fakes.stateMachine.transition(order, OrderState.PAID, Actor.webhook(), TransitionDetails.none());
        }
        if (target.ordinal() >= OrderState.DISPATCHED.ordinal() && target != OrderState.CREATED) {
            everythingNonBuyer.add(JSON.writeValueAsString(
                    dispatcher.dispatch(seller, orderId, new DispatchRequest("COURIER", null))));
        }
        boolean pastDispatch = target != OrderState.CREATED && target != OrderState.PAID
                && target != OrderState.DISPATCHED;
        if (target == OrderState.DISPATCHED || pastDispatch) {
            for (int i = 0; i < s.wrongAttempts(); i++) {
                String wrong = String.format("%04d", (Integer.parseInt(pin) + 1 + i) % 10_000);
                everythingNonBuyer.add(JSON.writeValueAsString(
                        delivery.deliver(seller, orderId, new DeliverRequest(wrong))));
            }
            if (s.wrongAttempts() == 5) {
                try {
                    delivery.deliver(seller, orderId, new DeliverRequest(pin));
                } catch (ApiException e) {
                    assertThat(e.getCode()).isEqualTo(ErrorCode.ORDER_LOCKED);
                    everythingNonBuyer.add(JSON.writeValueAsString(e.toResponse()));
                    everythingNonBuyer.add(String.valueOf(e.getMessage()));
                }
                adminService.unlockPin(new AdminPrincipal(UUID.randomUUID()), orderId);
                pin = pins.revealToBuyer(order);
            }
            // malformed and echoed input must not come back in errors
            try {
                delivery.deliver(seller, orderId, new DeliverRequest(pin + "x"));
            } catch (ApiException e) {
                everythingNonBuyer.add(JSON.writeValueAsString(e.toResponse()));
            }
        }
        if (pastDispatch) {
            everythingNonBuyer.add(JSON.writeValueAsString(
                    delivery.deliver(seller, orderId, new DeliverRequest(pin))));
            switch (target) {
                case RELEASABLE -> fakes.stateMachine.transition(order, OrderState.RELEASABLE,
                        Actor.system(), TransitionDetails.none());
                case PAID_OUT -> {
                    fakes.stateMachine.transition(order, OrderState.RELEASABLE, Actor.system(),
                            TransitionDetails.none());
                    fakes.stateMachine.transition(order, OrderState.PAID_OUT, Actor.admin(UUID.randomUUID()),
                            TransitionDetails.none());
                }
                case DISPUTED -> fakes.stateMachine.transition(order, OrderState.DISPUTED, Actor.buyer(),
                        TransitionDetails.none());
                case REFUNDED -> {
                    fakes.stateMachine.transition(order, OrderState.DISPUTED, Actor.buyer(),
                            TransitionDetails.none());
                    fakes.stateMachine.transition(order, OrderState.REFUNDED, Actor.admin(UUID.randomUUID()),
                            TransitionDetails.none());
                }
                default -> { }
            }
        }
        assertThat(order.getState()).isEqualTo(target);

        // Seller and admin side: wrong-state attempts with the real PIN must not echo it either.
        if (target != OrderState.DISPATCHED) {
            try {
                delivery.deliver(seller, orderId, new DeliverRequest(pin));
            } catch (ApiException e) {
                everythingNonBuyer.add(JSON.writeValueAsString(e.toResponse()));
            }
        }

        // Buyer view
        OrderViewService views = new OrderViewService(orders.repository, tokens, null, pins);
        OrderView withToken = views.view(orderId, token.token());
        boolean shouldShow = target == OrderState.PAID || target == OrderState.DISPATCHED;
        assertThat(withToken.deliveryPin()).isEqualTo(shouldShow ? pin : null);
        String viewJson = JSON.writeValueAsString(withToken);
        assertThat(viewJson.contains("deliveryPin")).isEqualTo(shouldShow);
        assertNoPin(withToken.toString(), pin);
        if (!shouldShow) {
            assertNoPin(viewJson, pin);
        }

        for (String badToken : new String[] {null, "", "wrong-" + token.token(), tokens.issue().token()}) {
            try {
                views.view(orderId, badToken);
                throw new AssertionError("a wrong token must be rejected");
            } catch (ApiException e) {
                assertThat(e.getCode()).isEqualTo(ErrorCode.FORBIDDEN);
                everythingNonBuyer.add(JSON.writeValueAsString(e.toResponse()));
            }
        }

        // Audit rows: every row, whole
        for (InMemoryEscrowFakes.AuditRow row : fakes.auditRows) {
            everythingNonBuyer.add(JSON.writeValueAsString(row));
        }

        for (String text : everythingNonBuyer) {
            assertNoPin(text, pin);
        }
    }

    // Feature: order-lifecycle-escrow, Property 15: PIN secrecy (decrypt failure message is generic)
    // **Validates: Requirements 15.4, 15.5**
    @Property(tries = 100)
    void decryptFailureErrorDoesNotRevealThePin(@ForAll("pinValues") String knownPin) throws Exception {
        InMemoryOrderRepository orders = new InMemoryOrderRepository();
        PinEncryptionKeyProvider keys = new PinEncryptionKeyProvider(
                Base64.getEncoder().encodeToString(new byte[32]));
        PinService pins = new PinService(keys, null, null);
        TokenService tokens = new TokenService();
        TokenService.IssuedToken token = tokens.issue();
        UUID orderId = UUID.randomUUID();
        Order order = new Order(orderId, UUID.randomUUID(), UUID.randomUUID(), 100_000, 0, 0, 100_000,
                "Ada", "08012345678", "Lagos", token.hash(), java.time.Instant.now(),
                java.time.Instant.now().plusSeconds(60));
        // sealed for a different order id, so decryption fails (the PIN is bound to its order)
        PinCrypto.Sealed foreign = PinCrypto.encrypt(keys.getKey(), UUID.randomUUID(), knownPin);
        order.storeEncryptedPin(foreign.ciphertext(), foreign.iv(), foreign.tag());
        orders.add(order);
        new InMemoryEscrowFakes().stateMachine.transition(order, OrderState.PAID, Actor.webhook(),
                TransitionDetails.none());

        OrderViewService views = new OrderViewService(orders.repository, tokens, null, pins);
        try {
            views.view(orderId, token.token());
            throw new AssertionError("decryption should fail");
        } catch (ApiException e) {
            assertThat(e.getCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
            assertNoPin(JSON.writeValueAsString(e.toResponse()), knownPin);
            assertNoPin(String.valueOf(e.getMessage()), knownPin);
        }
    }

    @Provide
    Arbitrary<String> pinValues() {
        return Arbitraries.integers().between(0, 9999).map(i -> String.format("%04d", i));
    }

    /** Removes ids and timestamps, then looks for the PIN as a standalone 4-digit token. */
    private static void assertNoPin(String text, String pin) {
        String scrubbed = INSTANTS.matcher(UUIDS.matcher(text).replaceAll("")).replaceAll("");
        assertThat(Pattern.compile("(?<![0-9])" + pin + "(?![0-9])").matcher(scrubbed).find())
                .as("PIN %s must not appear in: %s", pin, scrubbed)
                .isFalse();
    }
}
