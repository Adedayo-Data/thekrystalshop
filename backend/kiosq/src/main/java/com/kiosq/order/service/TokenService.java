package com.kiosq.order.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import org.springframework.stereotype.Component;

/**
 * Issues and checks the buyer's Order_Access_Token. The token is 32 random bytes, base64url encoded.
 * Only its SHA-256 hash (64 hex characters) is stored.
 */
@Component
public class TokenService {

    /** Request header that carries the token. */
    public static final String HEADER = "X-Order-Token";

    private final SecureRandom random = new SecureRandom();

    /** A new token and the hash to store. */
    public record IssuedToken(String token, String hash) {
    }

    public IssuedToken issue() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        return new IssuedToken(token, hash(token));
    }

    /** SHA-256 of the token as lowercase hex. */
    public String hash(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    /** Constant-time check of a presented token against the stored hash. Null or blank never matches. */
    public boolean matches(String presentedToken, String storedHash) {
        if (presentedToken == null || presentedToken.isBlank() || storedHash == null) {
            return false;
        }
        return MessageDigest.isEqual(
                hash(presentedToken).getBytes(StandardCharsets.UTF_8),
                storedHash.getBytes(StandardCharsets.UTF_8));
    }
}
