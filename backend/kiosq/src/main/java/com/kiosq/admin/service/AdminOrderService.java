package com.kiosq.admin.service;

import com.kiosq.audit.service.AuditService;
import com.kiosq.auth.AdminPrincipal;
import com.kiosq.common.Actor;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.order.entity.Order;
import com.kiosq.order.repository.OrderRepository;
import com.kiosq.security.crypto.PinCrypto;
import com.kiosq.security.crypto.PinService;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminOrderService {

    static final String PIN_UNLOCKED_ACTION = "PIN_UNLOCKED";

    private final OrderRepository orders;
    private final PinService pinService;
    private final AuditService audit;
    private final Clock clock;

    public AdminOrderService(OrderRepository orders, PinService pinService, AuditService audit, Clock clock) {
        this.orders = orders;
        this.pinService = pinService;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * Unlocks a PIN-locked order: resets the attempt count, issues a new encrypted PIN (the old one stops working)
     * and writes an audit row with the admin id and time. The PIN is never returned or recorded.
     */
    @Transactional
    public void unlockPin(AdminPrincipal admin, UUID orderId) {
        Order order = orders.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (!order.isPinLocked()) {
            throw new ApiException(ErrorCode.INVALID_TRANSITION, "Order is not PIN-locked");
        }
        PinCrypto.Sealed sealed = pinService.generateAndEncrypt(order.getId());
        order.resetPinLockWithNewPin(sealed.ciphertext(), sealed.iv(), sealed.tag());
        orders.save(order);
        audit.record(order.getId(), PIN_UNLOCKED_ACTION, order.getState(), order.getState(),
                Actor.admin(admin.id()), Map.of("unlockedAt", clock.instant().toString()));
    }
}
