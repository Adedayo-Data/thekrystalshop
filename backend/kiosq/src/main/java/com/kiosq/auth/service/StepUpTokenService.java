package com.kiosq.auth.service;

import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * The short pass a seller gets after typing a fresh emailed code, needed before sensitive changes such as payout
 * bank details. It is a signed token with {@code purpose=sensitive}, the seller id and a 5 minute life.
 *
 * <p>It carries no {@code role} claim, so the request filter never treats it as a sign-in. A normal access token has no
 * {@code purpose} claim, so it never passes here either.
 */
@Service
public class StepUpTokenService {

    public static final Duration TTL = Duration.ofMinutes(5);
    private static final String PURPOSE = "sensitive";

    public record Issued(String token, Instant expiresAt) {
    }

    private final SecretKey key;
    private final Clock clock;

    public StepUpTokenService(@Value("${kiosq.security.jwt-secret:}") String secret, Clock clock) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("JWT_SECRET must be at least 32 bytes");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.clock = clock;
    }

    public Issued issue(UUID sellerId) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(TTL);
        String token = Jwts.builder()
                .subject(sellerId.toString())
                .claim("purpose", PURPOSE)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .signWith(key)
                .compact();
        return new Issued(token, expiresAt);
    }

    /** Throws 403 STEP_UP_REQUIRED unless the token is valid, unexpired and was issued to this seller. */
    public void require(String token, UUID sellerId) {
        if (token == null || token.isBlank()) {
            throw required();
        }
        try {
            Claims claims = Jwts.parser().verifyWith(key)
                    .clock((io.jsonwebtoken.Clock) () -> Date.from(clock.instant()))
                    .build().parseSignedClaims(token.trim()).getPayload();
            boolean ok = PURPOSE.equals(claims.get("purpose", String.class))
                    && claims.get("role") == null
                    && sellerId.toString().equals(claims.getSubject());
            if (!ok) {
                throw required();
            }
        } catch (JwtException | IllegalArgumentException e) {
            throw required();
        }
    }

    private static ApiException required() {
        return new ApiException(ErrorCode.STEP_UP_REQUIRED,
                "Confirm it is you with a code from your email before changing this.");
    }
}
