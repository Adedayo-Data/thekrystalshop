package com.kiosq.security.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.order.entity.Order;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

/** Covers Requirements 6.5, 9.9, 15.4 and 15.13 without Spring; the audit path is covered by integration tests. */
class PinServiceTest {

    private final PinEncryptionKeyProvider keys =
            new PinEncryptionKeyProvider(Base64.getEncoder().encodeToString(new byte[32]));
    private final PinService service = new PinService(keys, null, null);

    private Order orderWithPin(UUID id) {
        Order o = new Order(id, UUID.randomUUID(), UUID.randomUUID(), 1000, 0, 0, 1000,
                "A", "08012345678", "Addr", "h".repeat(64), Instant.now(), Instant.now().plusSeconds(60));
        PinCrypto.Sealed s = service.generateAndEncrypt(id);
        o.storeEncryptedPin(s.ciphertext(), s.iv(), s.tag());
        return o;
    }

    @Property(tries = 50)
    void generatedPinIsFourDigits(@ForAll int ignored) {
        assertThat(service.generate()).matches("[0-9]{4}");
    }

    @Property(tries = 50)
    void revealedPinMatchesAndOthersDoNot(@ForAll("pins") String other) {
        Order o = orderWithPin(UUID.randomUUID());
        String pin = service.revealToBuyer(o);
        assertThat(pin).matches("[0-9]{4}");
        assertThat(service.matches(o, pin)).isTrue();
        assertThat(service.matches(o, other)).isEqualTo(other.equals(pin));
    }

    @net.jqwik.api.Provide
    net.jqwik.api.Arbitrary<String> pins() {
        return net.jqwik.api.Arbitraries.integers().between(0, 9999).map(i -> String.format("%04d", i));
    }

    @Example
    void malformedSubmissionNeverMatches() {
        Order o = orderWithPin(UUID.randomUUID());
        assertThat(service.matches(o, null)).isFalse();
        assertThat(service.matches(o, "12")).isFalse();
        assertThat(service.matches(o, "12345")).isFalse();
        assertThat(service.matches(o, "abcd")).isFalse();
    }

    @Example
    void orderWithoutPinFailsWithGenericInternalError() {
        // audit repository is null here: the audit write fails, is swallowed, and the generic error still surfaces
        Order o = new Order(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1000, 0, 0, 1000,
                "A", "08012345678", "Addr", "h".repeat(64), Instant.now(), Instant.now().plusSeconds(60));
        assertThatThrownBy(() -> service.revealToBuyer(o))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));
    }
}
