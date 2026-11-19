package com.kiosq.order.repository;

import com.kiosq.order.dto.PayoutQueueRow;
import com.kiosq.order.entity.Order;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    /** SELECT ... FOR UPDATE. Every service that changes an order loads it this way first. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") UUID id);

    Optional<Order> findByPaymentReference(String paymentReference);

    /** DELIVERED orders whose inspection window has ended (catch-up safe: no upper bound on lateness). */
    @Query("select o.id from Order o where o.state = com.kiosq.order.entity.OrderState.DELIVERED "
            + "and o.inspectionDeadline <= :now order by o.inspectionDeadline asc")
    List<UUID> findOverdueDeliveredIds(@Param("now") Instant now);

    /** CREATED orders that were not paid before expires_at. */
    @Query("select o.id from Order o where o.state = com.kiosq.order.entity.OrderState.CREATED "
            + "and o.expiresAt <= :now order by o.expiresAt asc")
    List<UUID> findExpiredCreatedIds(@Param("now") Instant now);

    /** RELEASABLE orders, oldest first, with the seller's bank details. */
    @Query("select new com.kiosq.order.dto.PayoutQueueRow(o, s) from Order o, "
            + "com.kiosq.seller.entity.Seller s where s.id = o.sellerId "
            + "and o.state = com.kiosq.order.entity.OrderState.RELEASABLE "
            + "order by o.releasableAt asc, o.id asc")
    List<PayoutQueueRow> findPayoutQueue();
}
