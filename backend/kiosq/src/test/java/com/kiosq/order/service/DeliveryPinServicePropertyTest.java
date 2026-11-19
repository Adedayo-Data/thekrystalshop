package com.kiosq.order.service;

import com.kiosq.auth.SellerPrincipal;
import com.kiosq.common.Actor;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.order.dto.DeliverRequest;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import com.kiosq.security.crypto.PinCrypto;
import com.kiosq.security.crypto.PinEncryptionKeyProvider;
import com.kiosq.security.crypto.PinService;
import com.kiosq.support.InMemoryEscrowFakes;
import com.kiosq.support.InMemoryOrderRepository;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKey;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** PIN entry properties, run against in-memory fakes (no Spring, no database). */
class DeliveryPinServicePropertyTest {

    private static final SecretKey KEY = PinEncryptionKeyProvider.parse(
            Base64.getEncoder().encodeToString(new byte[32]));

    /** A PIN service whose key is fixed. The audit repository and transaction manager are never reached on success. */
    private static final class Fixture {
        final InMemoryEscrowFakes fakes = new InMemoryEscrowFakes();
        final InMemoryOrderRepository repo = new InMemoryOrderRepository();
        final SellerPrincipal seller = new SellerPrincipal(UUID.randomUUID());
        final Order order;
        final DeliveryPinService service;

        Fixture(String pin) {
            UUID id = UUID.randomUUID();
            order = new Order(id, UUID.randomUUID(), seller.id(), 10_000L, 0L, 0L, 10_000L, "Ada", "08012345678",
                    "1 Lagos Road", "h".repeat(64), Instant.parse("2026-01-01T00:00:00Z"),
                    Instant.parse("2026-01-01T00:30:00Z"));
            fakes.stateMachine.transition(order, OrderState.PAID, Actor.webhook(), TransitionDetails.none());
            PinCrypto.Sealed sealed = PinCrypto.encrypt(KEY, id, pin);
            order.storeEncryptedPin(sealed.ciphertext(), sealed.iv(), sealed.tag());
            fakes.stateMachine.transition(order, OrderState.DISPATCHED, Actor.seller(seller.id()),
                    TransitionDetails.none());
            repo.add(order);
            PinEncryptionKeyProvider provider = new PinEncryptionKeyProvider(
                    Base64.getEncoder().encodeToString(new byte[32]));
            PinService pinService = new PinService(provider, null, null);
            service = new DeliveryPinService(repo.repository, fakes.stateMachine, pinService, fakes.auditService);
        }

        DeliveryPinOutcome enter(String pin) {
            return service.deliver(seller, order.getId(), new DeliverRequest(pin));
        }
    }

    record Scenario(String pin, List<String> attempts) {
    }

    private static Arbitrary<String> fourDigits() {
        return Arbitraries.strings().numeric().ofLength(4);
    }

    @Provide
    Arbitrary<Scenario> scenarios() {
        return fourDigits().flatMap(pin -> Arbitraries.frequencyOf(
                        net.jqwik.api.Tuple.of(3, fourDigits()),
                        net.jqwik.api.Tuple.of(1, Arbitraries.just(pin)))
                .list().ofMinSize(1).ofMaxSize(20)
                .map(list -> new Scenario(pin, list)));
    }

    @Provide
    Arbitrary<String> malformed() {
        Arbitrary<String> wrongLength = Arbitraries.strings().numeric().ofMinLength(0).ofMaxLength(10)
                .filter(s -> s.length() != 4);
        Arbitrary<String> nonDigit = Arbitraries.strings().ofLength(4).filter(s -> !s.matches("[0-9]{4}"));
        Arbitrary<String> padded = fourDigits().flatMap(d -> Arbitraries.of(" " + d, d + " ", d + "\n", "-" + d.substring(1),
                d.substring(1) + "x", "\u0664\u0665\u0666\u0667", "+123"));
        return Arbitraries.oneOf(wrongLength, nonDigit, padded, Arbitraries.just(""));
    }

    // Feature: order-lifecycle-escrow, Property 13: PIN attempt limit
    // **Validates: Requirements 9.1, 9.2, 9.4, 9.5, 16.8**
    @Property(tries = 1000)
    void pinAttemptLimit(@ForAll("scenarios") Scenario scenario) {
        Fixture f = new Fixture(scenario.pin());
        int wrong = 0;
        boolean delivered = false;
        for (String attempt : scenario.attempts()) {
            if (delivered) {
                break;
            }
            if (wrong >= 5) {
                assertThatThrownBy(() -> f.enter(attempt))
                        .isInstanceOfSatisfying(ApiException.class,
                                e -> assertThat(e.getCode()).isEqualTo(ErrorCode.ORDER_LOCKED));
                assertThat(f.order.getFailedPinAttempts()).isEqualTo(5);
                assertThat(f.order.getState()).isEqualTo(OrderState.DISPATCHED);
                continue;
            }
            DeliveryPinOutcome outcome = f.enter(attempt);
            if (attempt.equals(scenario.pin())) {
                assertThat(outcome).isInstanceOf(DeliveryPinOutcome.Delivered.class);
                assertThat(f.order.getState()).isEqualTo(OrderState.DELIVERED);
                delivered = true;
            } else {
                wrong++;
                assertThat(outcome).isInstanceOf(DeliveryPinOutcome.WrongPin.class);
                DeliveryPinOutcome.WrongPin w = (DeliveryPinOutcome.WrongPin) outcome;
                assertThat(w.attemptsLeft()).isEqualTo(5 - wrong);
                assertThat(w.nowLocked()).isEqualTo(wrong == 5);
                assertThat(f.order.isPinLocked()).isEqualTo(wrong == 5);
                assertThat(f.order.getFailedPinAttempts()).isEqualTo(wrong);
                assertThat(f.order.getState()).isEqualTo(OrderState.DISPATCHED);
            }
        }
        long lockRows = f.fakes.auditRows.stream().filter(r -> "PIN_LOCKED".equals(r.action())).count();
        assertThat(lockRows).isEqualTo(wrong >= 5 ? 1 : 0);
    }

    // Feature: order-lifecycle-escrow, Property 14: Malformed PINs never change state
    // **Validates: Requirements 9.3, 16.8**
    @Property(tries = 500)
    void malformedPinsNeverChangeState(@ForAll("malformed") String bad, @ForAll("preAttempts") int preWrong) {
        Fixture f = new Fixture("1234");
        for (int i = 0; i < preWrong; i++) {
            f.enter("0000");
        }
        int attemptsBefore = f.order.getFailedPinAttempts();
        OrderState stateBefore = f.order.getState();
        boolean lockedBefore = f.order.isPinLocked();
        int auditBefore = f.fakes.auditRows.size();
        int ledgerBefore = f.fakes.ledgerRows.size();

        assertThatThrownBy(() -> f.enter(bad))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));

        assertThat(f.order.getFailedPinAttempts()).isEqualTo(attemptsBefore);
        assertThat(f.order.getState()).isEqualTo(stateBefore);
        assertThat(f.order.isPinLocked()).isEqualTo(lockedBefore);
        assertThat(f.fakes.auditRows).hasSize(auditBefore);
        assertThat(f.fakes.ledgerRows).hasSize(ledgerBefore);
    }

    @Provide
    Arbitrary<Integer> preAttempts() {
        return Arbitraries.integers().between(0, 5);
    }
}
