package com.kiosq.release.service;

import com.kiosq.audit.service.AuditService;
import com.kiosq.common.Actor;
import com.kiosq.notify.Notifier;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import com.kiosq.order.repository.OrderRepository;
import com.kiosq.order.service.OrderStateMachine;
import com.kiosq.order.service.TransitionDetails;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Expires unpaid orders and moves overdue DELIVERED orders along: it asks the buyer to confirm, then releases
 * after the configured number of requests. Every order is handled in its own transaction under a row lock, and one
 * failing order never stops the others. Everything overdue is processed, so a long sleep is caught up in one run.
 */
@Service
public class ReleaseJob {

    public static final String CONFIRMATION_REQUESTED = "CONFIRMATION_REQUESTED";
    public static final String CONFIRMATION_REQUEST_FAILED = "CONFIRMATION_REQUEST_FAILED";

    private static final Logger log = LoggerFactory.getLogger(ReleaseJob.class);

    private final OrderRepository orders;
    private final OrderStateMachine stateMachine;
    private final AuditService auditService;
    private final Notifier notifier;
    private final ReleaseProperties properties;
    private final Clock clock;
    private final TransactionTemplate tx;

    public ReleaseJob(OrderRepository orders, OrderStateMachine stateMachine, AuditService auditService,
                      Notifier notifier, ReleaseProperties properties, Clock clock,
                      PlatformTransactionManager transactionManager) {
        this.orders = orders;
        this.stateMachine = stateMachine;
        this.auditService = auditService;
        this.notifier = notifier;
        this.properties = properties;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /**
     * The earliest moment a pass could have work: the first unpaid order to expire or the first inspection window
     * to end. Null when nothing is waiting. An order that is already overdue (for example one that failed, or one
     * waiting for another confirmation request) gives a time in the past, so the scheduler keeps running.
     */
    public Instant nextDueAt() {
        Instant expiry = orders.findEarliestUnpaidExpiry();
        Instant deadline = orders.findEarliestInspectionDeadline();
        if (expiry == null) {
            return deadline;
        }
        if (deadline == null) {
            return expiry;
        }
        return expiry.isBefore(deadline) ? expiry : deadline;
    }

    /** Runs one full pass. Safe to repeat: a second run with no new data changes nothing. */
    public void runOnce() {
        expireUnpaid();
        processOverdueDelivered();
    }

    private void expireUnpaid() {
        Instant now = clock.instant();
        List<UUID> ids = orders.findExpiredCreatedIds(now);
        for (UUID id : ids) {
            try {
                tx.executeWithoutResult(status -> expireOne(id));
            } catch (RuntimeException e) {
                log.error("Release job could not expire order {}: {}", id, e.getClass().getSimpleName());
            }
        }
    }

    private void expireOne(UUID id) {
        Order order = orders.findByIdForUpdate(id).orElse(null);
        if (order == null || order.getState() != OrderState.CREATED
                || order.getExpiresAt() == null || order.getExpiresAt().isAfter(clock.instant())) {
            return;
        }
        stateMachine.transition(order, OrderState.EXPIRED, Actor.system(), TransitionDetails.none());
    }

    private void processOverdueDelivered() {
        Instant now = clock.instant();
        List<UUID> ids = orders.findOverdueDeliveredIds(now);
        for (UUID id : ids) {
            try {
                tx.executeWithoutResult(status -> processOne(id));
            } catch (RuntimeException e) {
                log.error("Release job could not process order {}: {}", id, e.getClass().getSimpleName());
            }
        }
    }

    private void processOne(UUID id) {
        Order order = orders.findByIdForUpdate(id).orElse(null);
        if (order == null) {
            return;
        }
        Instant now = clock.instant();
        ReleaseConfig config = properties.toConfig();
        ReleaseCandidate candidate = new ReleaseCandidate(order.getState(), order.getInspectionDeadline(),
                order.getConfirmRequestCount(), order.getLastConfirmRequestAt());
        switch (ReleasePolicy.decide(candidate, now, config)) {
            case REQUEST_CONFIRMATION -> requestConfirmation(order, now);
            case RELEASE -> stateMachine.transition(order, OrderState.RELEASABLE, Actor.system(),
                    TransitionDetails.of(Map.of("reason", "INSPECTION_WINDOW_ENDED_NO_DISPUTE")));
            case NONE -> { }
        }
    }

    private void requestConfirmation(Order order, Instant now) {
        boolean sent = true;
        try {
            notifier.requestConfirmation(order);
        } catch (RuntimeException e) {
            sent = false;
            log.warn("Confirmation request failed for order {}: {}", order.getId(), e.getClass().getSimpleName());
        }
        int attempt = order.getConfirmRequestCount() + 1;
        order.setConfirmRequestCount(attempt);
        order.setLastConfirmRequestAt(now);
        orders.save(order);
        auditService.record(order.getId(), sent ? CONFIRMATION_REQUESTED : CONFIRMATION_REQUEST_FAILED,
                order.getState(), order.getState(), Actor.system(), Map.of("attempt", attempt));
    }
}
