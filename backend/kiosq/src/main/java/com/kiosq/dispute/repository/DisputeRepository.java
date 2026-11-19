package com.kiosq.dispute.repository;

import com.kiosq.dispute.entity.Dispute;
import com.kiosq.dispute.entity.DisputeStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DisputeRepository extends JpaRepository<Dispute, UUID> {
    Optional<Dispute> findByOrderId(UUID orderId);

    List<Dispute> findByStatusOrderByCreatedAtAsc(DisputeStatus status);
}
