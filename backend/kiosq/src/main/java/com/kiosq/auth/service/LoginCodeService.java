package com.kiosq.auth.service;

import com.kiosq.auth.entity.LoginCode;
import com.kiosq.auth.entity.LoginCode.Purpose;
import com.kiosq.auth.repository.LoginCodeRepository;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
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
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Creates and checks the 6-digit codes that are emailed to sellers. Only an HMAC of the code is stored, and the
 * HMAC covers the email and the purpose, so a code cannot be moved to another address or used for another action.
 * Nothing here logs a code or an email address.
 *
 * <p>Limits per email address and purpose (the IP limit lives in the rate limit filter):
 * one new code per {@link #COOLDOWN}, at most {@link #MAX_SENDS_PER_WINDOW} per {@link #WINDOW}, and
 * {@link #MAX_ATTEMPTS} wrong guesses per code.
 */
@Service
public class LoginCodeService {

    public static final String ENV_NAME = "OTP_HMAC_KEY";
    public static final Duration CODE_TTL = Duration.ofMinutes(10);
    public static final Duration COOLDOWN = Duration.ofSeconds(60);
    public static final Duration WINDOW = Duration.ofHours(1);
    public static final int MAX_SENDS_PER_WINDOW = 5;
    public static final int MAX_ATTEMPTS = 5;
    private static final int KEY_MIN_BYTES = 32;
    private static final String HMAC = "HmacSHA256";

    private final LoginCodeRepository codes;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final byte[] key;
    private final SecureRandom random = new SecureRandom();

    public LoginCodeService(LoginCodeRepository codes, PlatformTransactionManager txManager, Clock clock,
                            @Value("${kiosq.security.otp-hmac-key:}") String base64Key) {
        this.codes = codes;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
        this.key = parseKey(base64Key);
    }

    /** Fails startup, naming the variable and never its value. */
    static byte[] parseKey(String base64Key) {
        if (base64Key == null || base64Key.isBlank()) {
            throw new IllegalStateException(ENV_NAME + " is missing or empty");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64Key.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(ENV_NAME + " is not valid base64");
        }
        if (bytes.length < KEY_MIN_BYTES) {
            throw new IllegalStateException(ENV_NAME + " must decode to at least 32 bytes");
        }
        return bytes;
    }

    /**
     * Stores a fresh code for this email and purpose and returns it so the caller can email it. Returns empty when a
     * limit applies: the caller then sends nothing and answers exactly as if it had.
     */
    public Optional<String> issue(String emailLower, Purpose purpose) {
        String code = String.format("%06d", random.nextInt(1_000_000));
        Instant now = clock.instant();
        Integer stored = tx.execute(status -> codes.upsert(UUID.randomUUID(), emailLower, purpose.name(),
                hmac(emailLower, purpose, code), now, now.plus(CODE_TTL), now.minus(WINDOW), now.minus(COOLDOWN),
                MAX_SENDS_PER_WINDOW));
        return stored != null && stored > 0 ? Optional.of(code) : Optional.empty();
    }

    /**
     * True when the code is right, still open and not used before. The code is then used up. A wrong guess is counted
     * and the count is saved even though the caller answers with an error, because the answer is built outside the
     * transaction.
     */
    public boolean verify(String emailLower, Purpose purpose, String code) {
        if (code == null || !code.matches("[0-9]{6}")) {
            return false;
        }
        Instant now = clock.instant();
        String expected = hmac(emailLower, purpose, code);
        Boolean ok = tx.execute(status -> {
            Optional<LoginCode> found = codes.findForUpdate(emailLower, purpose.name());
            if (found.isEmpty() || !found.get().isOpen(now, MAX_ATTEMPTS)) {
                return false;
            }
            LoginCode row = found.get();
            if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                    row.getCodeHmac().getBytes(StandardCharsets.UTF_8))) {
                row.recordWrongGuess(MAX_ATTEMPTS, now);
                codes.save(row);
                return false;
            }
            row.consume(now);
            codes.save(row);
            return true;
        });
        return Boolean.TRUE.equals(ok);
    }

    /** Removes rows whose last send is more than two hours old. Their hourly window is long over. */
    public int deleteStale() {
        Instant cutoff = clock.instant().minus(WINDOW.multipliedBy(2));
        Integer n = tx.execute(status -> codes.deleteOlderThan(cutoff));
        return n == null ? 0 : n;
    }

    private String hmac(String emailLower, Purpose purpose, String code) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(key, HMAC));
            byte[] out = mac.doFinal((emailLower + "\n" + purpose.name() + "\n" + code).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(out);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("HMAC is not available", e);
        }
    }
}
