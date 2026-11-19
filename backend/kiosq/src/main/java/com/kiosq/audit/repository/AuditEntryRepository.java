package com.kiosq.audit.repository;

import com.kiosq.audit.entity.AuditEntry;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * Write-only access to the audit trail. Extends {@link Repository} (not JpaRepository) so there is no
 * save, update or delete method. {@code details} is a JSON string that must never hold a PIN, key, token or secret.
 */
public interface AuditEntryRepository extends Repository<AuditEntry, Long> {

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query(value = "INSERT INTO audit_entries "
            + "(order_id, action, actor_type, actor_id, admin_id, from_state, to_state, details) "
            + "VALUES (CAST(:orderId AS uuid), :action, :actorType, :actorId, CAST(:adminId AS uuid), "
            + ":fromState, :toState, CAST(:details AS jsonb))", nativeQuery = true)
    int insert(@Param("orderId") UUID orderId,
               @Param("action") String action,
               @Param("actorType") String actorType,
               @Param("actorId") String actorId,
               @Param("adminId") UUID adminId,
               @Param("fromState") String fromState,
               @Param("toState") String toState,
               @Param("details") String details);

    /** Writes the row only if {@code dedupeKey} is new. Returns 1 when written, 0 when it already existed. */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query(value = "INSERT INTO audit_entries "
            + "(order_id, action, actor_type, actor_id, admin_id, from_state, to_state, details, dedupe_key) "
            + "VALUES (CAST(:orderId AS uuid), :action, :actorType, :actorId, CAST(:adminId AS uuid), "
            + ":fromState, :toState, CAST(:details AS jsonb), :dedupeKey) "
            + "ON CONFLICT (dedupe_key) DO NOTHING", nativeQuery = true)
    int insertOnce(@Param("orderId") UUID orderId,
                   @Param("action") String action,
                   @Param("actorType") String actorType,
                   @Param("actorId") String actorId,
                   @Param("adminId") UUID adminId,
                   @Param("fromState") String fromState,
                   @Param("toState") String toState,
                   @Param("details") String details,
                   @Param("dedupeKey") String dedupeKey);
}
