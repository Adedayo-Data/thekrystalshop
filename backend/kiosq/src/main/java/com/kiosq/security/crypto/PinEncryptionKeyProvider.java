package com.kiosq.security.crypto;

import java.util.Base64;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Reads PIN_ENCRYPTION_KEY (base64, exactly 32 bytes) and exposes the AES key. Fails startup otherwise. */
@Component
public class PinEncryptionKeyProvider {

    public static final String ENV_NAME = "PIN_ENCRYPTION_KEY";
    private static final int KEY_BYTES = 32;

    private final SecretKey key;

    public PinEncryptionKeyProvider(@Value("${kiosq.security.pin-encryption-key:}") String base64Key) {
        this.key = parse(base64Key);
    }

    public SecretKey getKey() {
        return key;
    }

    /** Parses a base64 key. The error message names PIN_ENCRYPTION_KEY and never includes the value. */
    public static SecretKey parse(String base64Key) {
        if (base64Key == null || base64Key.isBlank()) {
            throw new IllegalStateException(ENV_NAME + " is missing or empty");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64Key.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(ENV_NAME + " is not valid base64");
        }
        if (bytes.length != KEY_BYTES) {
            throw new IllegalStateException(ENV_NAME + " must decode to exactly 32 bytes");
        }
        return new SecretKeySpec(bytes, "AES");
    }
}
