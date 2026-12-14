package com.kiosq.auth.service;

import com.kiosq.auth.entity.RefreshToken;
import com.kiosq.auth.repository.RefreshTokenRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Issues, rotates and revokes refresh tokens. The token itself is 32 random bytes and is stored only as a SHA-256
 * hash. Nothing here logs a token.
 *
 * <p>Rotation: using a token marks it as used and creates its successor with a fresh lifetime (sliding expiry).
 * A used token that comes back within {@link #REUSE_GRACE} is treated as a lost response (weak connection) and gets
 * another successor. After that window a used token that comes back means the token was copied, so every token from
 * the same sign-in is revoked.
 */
@Service
public class RefreshTokenService {

    public static final Duration REUSE_GRACE = Duration.ofSeconds(30);
    private static final Duration USED_TOKEN_RETENTION = Duration.ofDays(1);
    private static final Duration OLD_TOKEN_RETENTION = Duration.ofDays(7);
    private static final int MAX_TOKEN_LENGTH = 128;

    /** The seller and the new raw token to put in the cookie. */
    public record Rotated(UUID sellerId, String rawToken) {
    }

    private final RefreshTokenRepository tokens;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Duration ttl;
    private final SecureRandom random = new SecureRandom();

    public RefreshTokenService(RefreshTokenRepository tokens, PlatformTransactionManager txManager, Clock clock,
                               @Value("${kiosq.auth.refresh-ttl:P60D}") String ttl) {
        this.tokens = tokens;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
        this.ttl = Duration.parse(ttl.trim());
        if (this.ttl.isZero() || this.ttl.isNegative()) {
            throw new IllegalStateException("kiosq.auth.refresh-ttl must be positive");
        }
    }

    /** Starts a new sign-in chain for the seller and returns the raw token for the cookie. */
    public String startFamily(UUID sellerId, String userAgent) {
        Instant now = clock.instant();
        String raw = newRawToken();
        tx.executeWithoutResult(status -> tokens.save(
                new RefreshToken(sellerId, UUID.randomUUID(), hash(raw), DeviceLabel.from(userAgent), now,
                        now.plus(ttl))));
        return raw;
    }

    /** Returns the successor token, or empty when the token is unknown, expired, revoked or a replay. */
    public Optional<Rotated> rotate(String raw, String userAgent) {
        if (raw == null || raw.isBlank() || raw.length() > MAX_TOKEN_LENGTH) {
            return Optional.empty();
        }
        String hash = hash(raw);
        Instant now = clock.instant();
        // Returning normally commits, so a family revoked for replay stays revoked even though the caller answers 401.
        Optional<Rotated> result = tx.execute(status -> {
            Optional<RefreshToken> found = tokens.findByHashForUpdate(hash);
            if (found.isEmpty()) {
                return Optional.empty();
            }
            RefreshToken row = found.get();
            if (row.getRevokedAt() != null || row.isExpired(now)) {
                return Optional.empty();
            }
            if (row.getRotatedAt() == null) {
                row.markRotated(now);
            } else if (now.isBefore(row.getRotatedAt().plus(REUSE_GRACE))) {
                row.markUsed(now);
            } else {
                tokens.revokeFamily(row.getFamilyId(), now);
                return Optional.empty();
            }
            String next = newRawToken();
            tokens.save(new RefreshToken(row.getSellerId(), row.getFamilyId(), hash(next), row.getDeviceLabel(), now,
                    now.plus(ttl)));
            return Optional.of(new Rotated(row.getSellerId(), next));
        });
        return result == null ? Optional.empty() : result;
    }

    /** Signs out one device. Unknown tokens are ignored, so logout is safe to repeat. */
    public void revokeFamilyOf(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > MAX_TOKEN_LENGTH) {
            return;
        }
        Instant now = clock.instant();
        tx.executeWithoutResult(status ->
                tokens.findByHash(hash(raw)).ifPresent(row -> tokens.revokeFamily(row.getFamilyId(), now)));
    }

    /** Signs the seller out of every device. */
    public void revokeAll(UUID sellerId) {
        Instant now = clock.instant();
        tx.executeWithoutResult(status -> tokens.revokeAllForSeller(sellerId, now));
    }

    public int deleteStale() {
        Instant now = clock.instant();
        Integer n = tx.execute(status ->
                tokens.deleteStale(now.minus(USED_TOKEN_RETENTION), now.minus(OLD_TOKEN_RETENTION)));
        return n == null ? 0 : n;
    }

    private String newRawToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hash(String raw) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
