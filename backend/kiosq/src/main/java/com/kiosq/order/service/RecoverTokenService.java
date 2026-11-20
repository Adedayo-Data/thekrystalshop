package com.kiosq.order.service;

import com.kiosq.audit.service.AuditService;
import com.kiosq.common.Actor;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.order.dto.RecoverTokenResponse;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import com.kiosq.order.repository.OrderRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gives a buyer a new order token after proving the checkout phone number. Every failure is the same
 * FORBIDDEN, and the phone comparison always runs before the state is looked at. Nothing sensitive is logged.
 */
@Service
public class RecoverTokenService {

    /** Recovery is blocked in PAID and DISPATCHED so a seller cannot take over an active delivery PIN. */
    public static final Set<OrderState> RECOVERY_ALLOWED_STATES =
            EnumSet.of(OrderState.CREATED, OrderState.DELIVERED, OrderState.DISPUTED);

    static final String AUDIT_ACTION = "ORDER_TOKEN_RECOVERED";
    private static final String DUMMY_PHONE = "+0000000000000";

    private final OrderRepository orders;
    private final TokenService tokenService;
    private final AuditService auditService;

    public RecoverTokenService(OrderRepository orders, TokenService tokenService, AuditService auditService) {
        this.orders = orders;
        this.tokenService = tokenService;
        this.auditService = auditService;
    }

    /**
     * @param orderId front-door id, null when the path value was malformed
     * @param normalizedPhone an already validated, normalised phone
     */
    @Transactional
    public RecoverTokenResponse recover(UUID orderId, String normalizedPhone) {
        Order order = orderId == null ? null : orders.findByIdForUpdate(orderId).orElse(null);
        String storedPhone = order == null ? null : order.getBuyerPhone();
        String stored = storedPhone == null ? DUMMY_PHONE : storedPhone;
        boolean phoneMatches = constantTimeEquals(normalizedPhone, stored);
        if (order == null || !phoneMatches || !RECOVERY_ALLOWED_STATES.contains(order.getState())) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        TokenService.IssuedToken issued = tokenService.issue();
        order.replaceAccessTokenHash(issued.hash());
        orders.save(order);
        OrderState state = order.getState();
        auditService.record(order.getId(), AUDIT_ACTION, state, state, Actor.buyer(),
                Map.of("state", state.name()));
        return new RecoverTokenResponse(issued.token());
    }

    private static boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(sha256(a), sha256(b));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
