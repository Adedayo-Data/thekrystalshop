package com.kiosq.ledger.repository;

import com.kiosq.ledger.entity.LedgerEntry;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

    /**
     * Inserts one entry unless the idempotency key already exists.
     * Returns 1 when a row was written, 0 when the key was already present.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query(value = "INSERT INTO ledger_entries (order_id, entry_type, amount_kobo, idempotency_key) "
            + "VALUES (:orderId, :entryType, :amountKobo, :idempotencyKey) "
            + "ON CONFLICT (idempotency_key) DO NOTHING", nativeQuery = true)
    int insertIfAbsent(@Param("orderId") UUID orderId,
                       @Param("entryType") String entryType,
                       @Param("amountKobo") long amountKobo,
                       @Param("idempotencyKey") String idempotencyKey);

    Optional<LedgerEntry> findByIdempotencyKey(String idempotencyKey);

    List<LedgerEntry> findByOrderIdOrderByIdAsc(UUID orderId);

    @Query("select coalesce(sum(e.amountKobo), 0) from LedgerEntry e where e.orderId = :orderId")
    long sumByOrderId(@Param("orderId") UUID orderId);
}
