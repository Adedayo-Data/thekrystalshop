package com.kiosq.auth.service;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Date;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Signs seller and admin JWTs with the same HMAC key construction as JwtAuthFilter, so the filter
 * verifies what this class issues. Claims: sub (id), role, iat, exp.
 */
@Component
public class JwtIssuer {

    public enum Role { SELLER, ADMIN }

    private final SecretKey key;
    private final Duration sellerTtl;
    private final Duration adminTtl;
    private final Clock clock;

    public JwtIssuer(@Value("${kiosq.security.jwt-secret:}") String secret,
            @Value("${kiosq.security.jwt-seller-ttl:}") String sellerTtl,
            @Value("${kiosq.security.jwt-admin-ttl:}") String adminTtl,
            Clock clock) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("JWT_SECRET is missing or empty");
        }
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalStateException("JWT_SECRET must be at least 32 bytes");
        }
        this.key = Keys.hmacShaKeyFor(bytes);
        this.sellerTtl = parseTtl("JWT_SELLER_TTL", sellerTtl);
        this.adminTtl = parseTtl("JWT_ADMIN_TTL", adminTtl);
        this.clock = clock;
    }

    /** A signed token and the moment it stops working. */
    public record Issued(String token, Instant expiresAt) {
    }

    /** Claims: sub = id, role = SELLER or ADMIN, iat = now, exp = now + ttl(role). */
    public String issue(UUID subject, Role role) {
        return issueWithExpiry(subject, role).token();
    }

    /** Same token as {@link #issue}, with its expiry so the API can tell the app when to refresh. */
    public Issued issueWithExpiry(UUID subject, Role role) {
        Instant now = clock.instant();
        Duration ttl = role == Role.ADMIN ? adminTtl : sellerTtl;
        Instant expiresAt = now.plus(ttl);
        String token = Jwts.builder()
                .subject(subject.toString())
                .claim("role", role.name())
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .signWith(key)
                .compact();
        return new Issued(token, expiresAt);
    }

    /** Throws IllegalStateException naming the variable. The value is never echoed. */
    static Duration parseTtl(String envName, String value) {
        String message = envName + " must be a positive ISO-8601 duration";
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(message);
        }
        Duration parsed;
        try {
            parsed = Duration.parse(value.trim());
        } catch (DateTimeParseException e) {
            throw new IllegalStateException(message);
        }
        if (parsed.isZero() || parsed.isNegative()) {
            throw new IllegalStateException(message);
        }
        return parsed;
    }
}
