package com.kiosq.order.service;

import com.kiosq.audit.service.AuditService;
import com.kiosq.common.Actor;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.ledger.service.LedgerService;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only class allowed to change {@code Order.state}. It must run inside the caller's transaction, after the
 * caller has locked the order row. The ledger and audit writes join that transaction, so any failure rolls
 * back the state change too.
 */
@Component
public class OrderStateMachine {

    /** Length of the buyer's inspection window after delivery. */
    public static final Duration INSPECTION_WINDOW = Duration.ofHours(24);

    /** Proof that a state change comes from the state machine. Only this class can create one. */
    public static final class Permit {
        private Permit() {
        }
    }

    private static final Permit PERMIT = new Permit();

    private final LedgerService ledgerService;
    private final AuditService auditService;
    private final Clock clock;

    public OrderStateMachine(LedgerService ledgerService, AuditService auditService, Clock clock) {
        this.ledgerService = ledgerService;
        this.auditService = auditService;
        this.clock = clock;
    }

    /** Optional, so unit tests can build this class without it. Tells the release scheduler an order changed. */
    private OrderActivity activity;

    @Autowired(required = false)
    public void setOrderActivity(OrderActivity activity) {
        this.activity = activity;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Order transition(Order order, OrderState target, Actor actor, TransitionDetails details) {
        OrderState from = order.getState();
        if (!OrderTransitions.isAllowed(from, target)) {
            throw new ApiException(ErrorCode.INVALID_TRANSITION);
        }
        Instant now = clock.instant();
        order.changeState(target, PERMIT);
        applyTimestamps(order, target, now);
        ledgerService.appendFor(order, from, target);
        auditService.record(order, from, target, actor, details == null ? null : details.audit());
        if (activity != null) {
            activity.changed();
        }
        return order;
    }

    private static void applyTimestamps(Order order, OrderState target, Instant now) {
        switch (target) {
            case PAID -> order.setPaidAt(now);
            case DISPATCHED -> order.setDispatchedAt(now);
            case DELIVERED -> {
                order.setDeliveredAt(now);
                order.setInspectionDeadline(now.plus(INSPECTION_WINDOW));
            }
            case RELEASABLE -> order.setReleasableAt(now);
            case PAID_OUT -> order.setPaidOutAt(now);
            default -> { }
        }
    }
}
