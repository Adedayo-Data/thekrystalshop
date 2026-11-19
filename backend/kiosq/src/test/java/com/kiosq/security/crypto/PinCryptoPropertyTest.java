package com.kiosq.security.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class PinCryptoPropertyTest {

    @Provide
    Arbitrary<String> pins() {
        return Arbitraries.integers().between(0, 9999).map(i -> String.format("%04d", i));
    }

    @Provide
    Arbitrary<UUID> orderIds() {
        return Arbitraries.randomValue(r -> new UUID(r.nextLong(), r.nextLong()));
    }

    @Provide
    Arbitrary<SecretKey> keys() {
        return Arbitraries.bytes().array(byte[].class).ofSize(32).map(b -> new SecretKeySpec(b, "AES"));
    }

    // Feature: order-lifecycle-escrow, Property 10: PIN encryption round trip
    // **Validates: Requirements 6.5, 15.14, 15.15**
    @Property(tries = 1000)
    void pinRoundTrip(@ForAll("pins") String pin, @ForAll("orderIds") UUID orderId, @ForAll("keys") SecretKey key)
            throws Exception {
        PinCrypto.Sealed sealed = PinCrypto.encrypt(key, orderId, pin);
        assertThat(PinCrypto.decrypt(key, orderId, sealed)).isEqualTo(pin);
    }

    @Example
    void everyPinFrom0000To9999RoundTrips() throws Exception {
        SecretKey key = new SecretKeySpec(new byte[32], "AES");
        UUID orderId = UUID.randomUUID();
        for (int i = 0; i <= 9999; i++) {
            String pin = String.format("%04d", i);
            assertThat(PinCrypto.decrypt(key, orderId, PinCrypto.encrypt(key, orderId, pin))).isEqualTo(pin);
        }
    }

    // Feature: order-lifecycle-escrow, Property 11: Fresh IVs and tamper detection
    // **Validates: Requirements 15.12, 15.13**
    @Property(tries = 200)
    void encryptionsUseFreshIvs(@ForAll("pins") String pin, @ForAll("orderIds") UUID orderId,
            @ForAll("keys") SecretKey key) {
        PinCrypto.Sealed a = PinCrypto.encrypt(key, orderId, pin);
        PinCrypto.Sealed b = PinCrypto.encrypt(key, orderId, pin);
        assertThat(a.iv()).isNotEqualTo(b.iv());
        byte[] ca = concat(a.ciphertext(), a.tag());
        byte[] cb = concat(b.ciphertext(), b.tag());
        assertThat(ca).isNotEqualTo(cb);
    }

    // Feature: order-lifecycle-escrow, Property 11: Fresh IVs and tamper detection
    // **Validates: Requirements 15.12, 15.13**
    @Property(tries = 300)
    void anySingleBitFlipFailsDecryption(@ForAll("pins") String pin, @ForAll("orderIds") UUID orderId,
            @ForAll("keys") SecretKey key, @ForAll("fieldIndex") int field, @ForAll("bitIndex") int bit) {
        PinCrypto.Sealed s = PinCrypto.encrypt(key, orderId, pin);
        PinCrypto.Sealed tampered;
        UUID id = orderId;
        switch (field) {
            case 0 -> tampered = new PinCrypto.Sealed(flip(s.ciphertext(), bit), s.iv(), s.tag());
            case 1 -> tampered = new PinCrypto.Sealed(s.ciphertext(), flip(s.iv(), bit), s.tag());
            case 2 -> tampered = new PinCrypto.Sealed(s.ciphertext(), s.iv(), flip(s.tag(), bit));
            default -> {
                tampered = s;
                byte[] idBytes = flip(PinCrypto.uuidBytes(orderId), bit);
                java.nio.ByteBuffer bb = java.nio.ByteBuffer.wrap(idBytes);
                id = new UUID(bb.getLong(), bb.getLong());
            }
        }
        final UUID finalId = id;
        assertThatThrownBy(() -> PinCrypto.decrypt(key, finalId, tampered)).isInstanceOf(PinDecryptionException.class);
    }

    @Provide
    Arbitrary<Integer> fieldIndex() {
        return Arbitraries.integers().between(0, 3);
    }

    @Provide
    Arbitrary<Integer> bitIndex() {
        return Arbitraries.integers().between(0, 31);
    }

    // Feature: order-lifecycle-escrow, Property 12: Key validation
    // **Validates: Requirements 15.10, 15.11**
    @Property(tries = 300)
    void keyAcceptedIffBase64Of32Bytes(@ForAll("keyLengths") int length) {
        byte[] bytes = new byte[length];
        new java.util.Random(length).nextBytes(bytes);
        String value = Base64.getEncoder().encodeToString(bytes);
        if (length == 32) {
            SecretKey key = PinEncryptionKeyProvider.parse(value);
            assertThat(key.getEncoded()).isEqualTo(bytes);
        } else {
            assertThatThrownBy(() -> PinEncryptionKeyProvider.parse(value))
                    .isInstanceOf(IllegalStateException.class)
                    .satisfies(e -> {
                        if (!value.isBlank()) {
                            assertThat(e.getMessage()).doesNotContain(value);
                        }
                    });
        }
    }

    @Provide
    Arbitrary<Integer> keyLengths() {
        return Arbitraries.integers().between(0, 64);
    }

    // Feature: order-lifecycle-escrow, Property 12: Key validation
    // **Validates: Requirements 15.10, 15.11**
    @Property(tries = 200)
    void nonBase64IsRejectedWithoutEchoingValue(@ForAll("nonBase64") String value) {
        assertThatThrownBy(() -> PinEncryptionKeyProvider.parse(value))
                .isInstanceOf(IllegalStateException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain(value));
    }

    @Provide
    Arbitrary<String> nonBase64() {
        Arbitrary<String> junk = Arbitraries.strings().withChars("!@#$%^&*()[]{}<>?~|").ofMinLength(8).ofMaxLength(60);
        Arbitrary<String> prefix = Arbitraries.strings().withCharRange('a', 'z').ofMaxLength(20);
        return net.jqwik.api.Combinators.combine(prefix, junk).as((p, j) -> p + j);
    }

    // Feature: order-lifecycle-escrow, Property 36: PIN is bound to its order
    // **Validates: Requirements 16.20**
    @Property(tries = 1000)
    void pinIsBoundToItsOrder(@ForAll("pins") String pin, @ForAll("orderIds") UUID orderA,
            @ForAll("orderIds") UUID orderB, @ForAll("keys") SecretKey key) throws Exception {
        net.jqwik.api.Assume.that(!orderA.equals(orderB));
        PinCrypto.Sealed sealed = PinCrypto.encrypt(key, orderA, pin);
        assertThat(PinCrypto.decrypt(key, orderA, sealed)).isEqualTo(pin);
        assertThatThrownBy(() -> PinCrypto.decrypt(key, orderB, sealed)).isInstanceOf(PinDecryptionException.class);
    }

    private static byte[] flip(byte[] in, int bit) {
        byte[] out = Arrays.copyOf(in, in.length);
        int pos = bit % (out.length * 8);
        out[pos / 8] ^= (byte) (1 << (pos % 8));
        return out;
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
