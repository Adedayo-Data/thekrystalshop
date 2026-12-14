package com.kiosq.auth.repository;

import com.kiosq.auth.entity.LoginCode;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LoginCodeRepository extends JpaRepository<LoginCode, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from LoginCode c where c.emailLower = :email and c.purpose = :purpose")
    Optional<LoginCode> findForUpdate(@Param("email") String email, @Param("purpose") String purpose);

    /**
     * Stores a new code for (email, purpose) in one statement, so two requests at the same moment cannot both pass the
     * limits. Returns 1 when the code was stored (send the email) and 0 when a limit applies (send nothing):
     * <ul>
     *   <li>the last code was stored less than the cooldown ago ({@code cooldownCutoff} is now minus the cooldown), or</li>
     *   <li>the hourly window already holds {@code maxPerWindow} sends ({@code windowCutoff} is now minus the window).</li>
     * </ul>
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            INSERT INTO login_codes (id, email_lower, purpose, code_hmac, attempts, created_at, expires_at,
                                     consumed_at, window_started_at, sends_in_window)
            VALUES (:id, :email, :purpose, :hmac, 0, :now, :expiresAt, NULL, :now, 1)
            ON CONFLICT (email_lower, purpose) DO UPDATE SET
                code_hmac = EXCLUDED.code_hmac,
                attempts = 0,
                created_at = EXCLUDED.created_at,
                expires_at = EXCLUDED.expires_at,
                consumed_at = NULL,
                window_started_at = CASE WHEN login_codes.window_started_at <= :windowCutoff
                                         THEN EXCLUDED.created_at ELSE login_codes.window_started_at END,
                sends_in_window = CASE WHEN login_codes.window_started_at <= :windowCutoff
                                       THEN 1 ELSE login_codes.sends_in_window + 1 END
            WHERE login_codes.created_at <= :cooldownCutoff
              AND (login_codes.window_started_at <= :windowCutoff OR login_codes.sends_in_window < :maxPerWindow)
            """, nativeQuery = true)
    int upsert(@Param("id") UUID id, @Param("email") String email, @Param("purpose") String purpose,
               @Param("hmac") String hmac, @Param("now") Instant now, @Param("expiresAt") Instant expiresAt,
               @Param("windowCutoff") Instant windowCutoff, @Param("cooldownCutoff") Instant cooldownCutoff,
               @Param("maxPerWindow") int maxPerWindow);

    /** Removes rows whose last send is older than the cutoff. The hourly window is long over by then. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from LoginCode c where c.createdAt < :cutoff")
    int deleteOlderThan(@Param("cutoff") Instant cutoff);
}
