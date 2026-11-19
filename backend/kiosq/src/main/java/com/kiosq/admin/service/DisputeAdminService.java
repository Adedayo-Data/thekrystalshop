package com.kiosq.admin.service;

import com.kiosq.admin.dto.DisputeView;
import com.kiosq.auth.AdminPrincipal;
import com.kiosq.common.Actor;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.dispute.entity.Dispute;
import com.kiosq.dispute.entity.DisputeStatus;
import com.kiosq.dispute.repository.DisputeRepository;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import com.kiosq.order.repository.OrderRepository;
import com.kiosq.order.service.OrderStateMachine;
import com.kiosq.order.service.TransitionDetails;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DisputeAdminService {

    static final int MAX_REFERENCE_LENGTH = 100;

    private final DisputeRepository disputes;
    private final OrderRepository orders;
    private final OrderStateMachine stateMachine;
    private final EntityManager entityManager;
    private final Clock clock;

    public DisputeAdminService(DisputeRepository disputes, OrderRepository orders,
                               OrderStateMachine stateMachine, EntityManager entityManager, Clock clock) {
        this.disputes = disputes;
        this.orders = orders;
        this.stateMachine = stateMachine;
        this.entityManager = entityManager;
        this.clock = clock;
    }

    /** Disputes oldest first, optionally filtered by status. */
    @Transactional(readOnly = true)
    public List<DisputeView> list(String statusFilter) {
        List<Dispute> found;
        if (statusFilter == null) {
            found = disputes.findAll().stream()
                    .sorted(java.util.Comparator.comparing(Dispute::getCreatedAt)
                            .thenComparing(Dispute::getId))
                    .toList();
        } else {
            DisputeStatus status;
            try {
                status = DisputeStatus.valueOf(statusFilter);
            } catch (IllegalArgumentException e) {
                throw new ApiException(ErrorCode.VALIDATION_ERROR,
                        "status must be OPEN, RESOLVED_REFUND or RESOLVED_RELEASE");
            }
            found = disputes.findByStatusOrderByCreatedAtAsc(status);
        }
        return found.stream().map(DisputeAdminService::toView).toList();
    }

    @Transactional
    public DisputeView resolve(AdminPrincipal admin, UUID disputeId, String rawDecision, String rawReference) {
        Decision decision = parseDecision(rawDecision);
        String reference = rawReference == null ? "" : rawReference.trim();
        if (decision == Decision.REFUND
                && (reference.isEmpty() || reference.length() > MAX_REFERENCE_LENGTH)) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR,
                    "refundTransferReference must be 1 to 100 characters");
        }

        Dispute dispute = disputes.findById(disputeId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        Order order = orders.findByIdForUpdate(dispute.getOrderId())
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        // Re-read under the order lock so a concurrent resolution is seen.
        entityManager.refresh(dispute);

        if (dispute.getStatus() != DisputeStatus.OPEN) {
            if (decision == Decision.REFUND
                    && dispute.getStatus() == DisputeStatus.RESOLVED_REFUND
                    && reference.equals(dispute.getRefundTransferReference())) {
                return toView(dispute);
            }
            throw new ApiException(ErrorCode.DISPUTE_ALREADY_RESOLVED);
        }
        if (order.getState() != OrderState.DISPUTED) {
            throw new ApiException(ErrorCode.INVALID_TRANSITION);
        }

        Instant now = clock.instant();
        OrderState target = decision == Decision.REFUND ? OrderState.REFUNDED : OrderState.RELEASABLE;
        DisputeStatus resolution = decision == Decision.REFUND
                ? DisputeStatus.RESOLVED_REFUND : DisputeStatus.RESOLVED_RELEASE;

        // The state machine writes the single audit row; the facts of the decision go into its details.
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("decision", decision.name());
        details.put("disputeId", dispute.getId().toString());
        details.put("orderId", order.getId().toString());
        details.put("resolvedAt", now.toString());
        if (decision == Decision.REFUND) {
            details.put("refundTransferReference", reference);
        }
        dispute.resolve(resolution, admin.id(), decision == Decision.REFUND ? reference : null, now);
        stateMachine.transition(order, target, Actor.admin(admin.id()), TransitionDetails.of(details));
        disputes.saveAndFlush(dispute);
        return toView(dispute);
    }

    private static Decision parseDecision(String raw) {
        if (raw != null) {
            for (Decision d : Decision.values()) {
                if (d.name().equals(raw)) {
                    return d;
                }
            }
        }
        throw new ApiException(ErrorCode.VALIDATION_ERROR, "decision must be REFUND or RELEASE");
    }

    private static DisputeView toView(Dispute d) {
        return new DisputeView(d.getId(), d.getOrderId(), d.getReason().name(), d.getNote(),
                Arrays.asList(d.getPhotoUrls()), d.getStatus().name(), d.getRefundTransferReference(),
                d.getCreatedAt(), d.getResolvedAt());
    }

    private enum Decision { REFUND, RELEASE }
}
