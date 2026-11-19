package com.kiosq.order.service;

import com.kiosq.audit.service.AuditService;
import com.kiosq.auth.SellerPrincipal;
import com.kiosq.common.Actor;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.order.dto.DeliverRequest;
import com.kiosq.order.dto.DeliverResponse;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import com.kiosq.order.repository.OrderRepository;
import com.kiosq.security.crypto.PinService;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Handles the delivery PIN entered by the seller or delivery person. The PIN is never stored, logged or audited. */
@Service
public class DeliveryPinService {

    static final String PIN_LOCKED_ACTION = "PIN_LOCKED";

    private final OrderRepository orders;
    private final OrderStateMachine stateMachine;
    private final PinService pinService;
    private final AuditService auditService;

    public DeliveryPinService(OrderRepository orders, OrderStateMachine stateMachine,
                              PinService pinService, AuditService auditService) {
        this.orders = orders;
        this.stateMachine = stateMachine;
        this.pinService = pinService;
        this.auditService = auditService;
    }

    /** Checks the PIN. Wrong PINs commit the new count and come back as an outcome, never as an exception. */
    @Transactional
    public DeliveryPinOutcome deliver(SellerPrincipal seller, UUID orderId, DeliverRequest request) {
        String pin = request == null ? null : request.pin();
        if (pin == null || !isFourDigits(pin)) {
            // Shape check first: no database access, attempt count unchanged.
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "The PIN must be exactly 4 digits.");
        }
        Order order = orders.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (!order.getSellerId().equals(seller.id())) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        if (order.getState() != OrderState.DISPATCHED) {
            throw new ApiException(ErrorCode.INVALID_TRANSITION);
        }
        if (order.isPinLocked()) {
            throw new ApiException(ErrorCode.ORDER_LOCKED);
        }
        if (pinService.matches(order, pin)) {
            order.resetFailedPinAttempts();
            stateMachine.transition(order, OrderState.DELIVERED, Actor.seller(seller.id()),
                    TransitionDetails.none());
            orders.save(order);
            return new DeliveryPinOutcome.Delivered(new DeliverResponse(
                    order.getId(), order.getState().name(), order.getDeliveredAt(), order.getInspectionDeadline()));
        }
        int used = order.registerFailedPinAttempt();
        boolean locked = order.isPinLocked();
        orders.save(order);
        if (locked) {
            auditService.record(order.getId(), PIN_LOCKED_ACTION, null, null, Actor.seller(seller.id()),
                    Map.of("failedAttempts", used, "adminActionRequired", true));
        }
        return new DeliveryPinOutcome.WrongPin(Math.max(0, 5 - used), locked);
    }

    private static boolean isFourDigits(String s) {
        if (s.length() != 4) {
            return false;
        }
        for (int i = 0; i < 4; i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }
}
