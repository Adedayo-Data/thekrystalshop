package com.kiosq.auth.repository;

import com.kiosq.auth.entity.RefreshToken;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from RefreshToken t where t.tokenHash = :hash")
    Optional<RefreshToken> findByHashForUpdate(@Param("hash") String hash);

    @Query("select t from RefreshToken t where t.tokenHash = :hash")
    Optional<RefreshToken> findByHash(@Param("hash") String hash);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update RefreshToken t set t.revokedAt = :now where t.familyId = :familyId and t.revokedAt is null")
    int revokeFamily(@Param("familyId") UUID familyId, @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update RefreshToken t set t.revokedAt = :now where t.sellerId = :sellerId and t.revokedAt is null")
    int revokeAllForSeller(@Param("sellerId") UUID sellerId, @Param("now") Instant now);

    /**
     * Removes tokens that can no longer matter: used-up tokens after a day (long past the reuse grace window),
     * and expired or revoked tokens after the longer cutoff.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from RefreshToken t where t.rotatedAt < :rotatedCutoff or t.expiresAt < :oldCutoff "
            + "or t.revokedAt < :oldCutoff")
    int deleteStale(@Param("rotatedCutoff") Instant rotatedCutoff, @Param("oldCutoff") Instant oldCutoff);
}
