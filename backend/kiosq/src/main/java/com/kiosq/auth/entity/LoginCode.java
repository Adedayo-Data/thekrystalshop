package com.kiosq.auth.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * An emailed one-time code. Only the HMAC of the code is stored. The row is created and overwritten by
 * {@code LoginCodeRepository.upsert}, never by JPA, so this class is read and updated only.
 */
@Entity
@Table(name = "login_codes")
public class LoginCode {

    public enum Purpose { LOGIN, STEP_UP }

    @Id
    private UUID id;

    @Column(name = "email_lower", nullable = false, length = 254)
    private String emailLower;

    @Column(name = "purpose", nullable = false, length = 10)
    private String purpose;

    @Column(name = "code_hmac", nullable = false, length = 64)
    private String codeHmac;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    protected LoginCode() {
    }

    public UUID getId() { return id; }
    public String getEmailLower() { return emailLower; }
    public String getCodeHmac() { return codeHmac; }
    public int getAttempts() { return attempts; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getConsumedAt() { return consumedAt; }

    public boolean isOpen(Instant now, int maxAttempts) {
        return consumedAt == null && expiresAt.isAfter(now) && attempts < maxAttempts;
    }

    public void recordWrongGuess(int maxAttempts, Instant now) {
        attempts++;
        if (attempts >= maxAttempts) {
            consumedAt = now;
        }
    }

    public void consume(Instant now) {
        consumedAt = now;
    }
}
