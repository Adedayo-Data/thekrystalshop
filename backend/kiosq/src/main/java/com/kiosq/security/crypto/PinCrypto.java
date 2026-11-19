package com.kiosq.security.crypto;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** AES-256-GCM encryption of 4-digit delivery PINs, bound to the order id as associated data. */
public final class PinCrypto {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int TAG_BITS = 128;
    private static final int TAG_BYTES = 16;
    private static final int IV_BYTES = 12;
    private static final int PIN_LENGTH = 4;
    private static final SecureRandom RANDOM = new SecureRandom();

    private PinCrypto() {
    }

    public record Sealed(byte[] ciphertext, byte[] iv, byte[] tag) {
    }

    public static Sealed encrypt(SecretKey key, UUID orderId, String pin4Digits) {
        if (pin4Digits == null || !pin4Digits.matches("[0-9]{4}")) {
            throw new IllegalArgumentException("PIN must be exactly 4 digits");
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(uuidBytes(orderId));
            byte[] out = cipher.doFinal(pin4Digits.getBytes(StandardCharsets.US_ASCII));
            return new Sealed(
                    Arrays.copyOfRange(out, 0, PIN_LENGTH),
                    iv,
                    Arrays.copyOfRange(out, PIN_LENGTH, PIN_LENGTH + TAG_BYTES));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("PIN encryption failed");
        }
    }

    public static String decrypt(SecretKey key, UUID orderId, Sealed sealed) throws PinDecryptionException {
        if (sealed == null || sealed.ciphertext() == null || sealed.iv() == null || sealed.tag() == null
                || sealed.ciphertext().length != PIN_LENGTH
                || sealed.iv().length != IV_BYTES
                || sealed.tag().length != TAG_BYTES) {
            throw new PinDecryptionException();
        }
        try {
            byte[] input = new byte[PIN_LENGTH + TAG_BYTES];
            System.arraycopy(sealed.ciphertext(), 0, input, 0, PIN_LENGTH);
            System.arraycopy(sealed.tag(), 0, input, PIN_LENGTH, TAG_BYTES);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, sealed.iv()));
            cipher.updateAAD(uuidBytes(orderId));
            String pin = new String(cipher.doFinal(input), StandardCharsets.US_ASCII);
            if (!pin.matches("[0-9]{4}")) {
                throw new PinDecryptionException();
            }
            return pin;
        } catch (GeneralSecurityException | RuntimeException e) {
            throw new PinDecryptionException();
        }
    }

    /** Most-significant 8 bytes then least-significant 8 bytes, big-endian. */
    static byte[] uuidBytes(UUID id) {
        return ByteBuffer.allocate(16)
                .putLong(id.getMostSignificantBits())
                .putLong(id.getLeastSignificantBits())
                .array();
    }
}
