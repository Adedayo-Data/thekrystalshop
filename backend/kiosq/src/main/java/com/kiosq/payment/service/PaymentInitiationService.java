package com.kiosq.payment.service;

import com.kiosq.audit.service.AuditService;
import com.kiosq.common.Actor;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import com.kiosq.order.repository.OrderRepository;
import com.kiosq.order.service.TokenService;
import com.kiosq.payment.client.FlutterwaveClient;
import com.kiosq.payment.client.InitiatePaymentRequest;
import com.kiosq.payment.client.InitiatePaymentResponse;
import com.kiosq.payment.client.PaymentInitiationException;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Starts a Flutterwave hosted checkout for an order (Requirement 17). The whole flow, including the single
 * Flutterwave call, runs in one transaction under the order's row lock. A failed call throws, so the reference,
 * the audit row and the link are all rolled back.
 */
@Service
public class PaymentInitiationService {

    public static final String ACTION_PAYMENT_INITIATED = "PAYMENT_INITIATED";
    static final String CURRENCY = "NGN";

    private static final Logger log = LoggerFactory.getLogger(PaymentInitiationService.class);

    private final OrderRepository orderRepository;
    private final TokenService tokenService;
    private final AuditService auditService;
    private final FlutterwaveClient flutterwaveClient;
    private final EntityManager entityManager;
    private final Clock clock;
    private final String frontendOrigin;
    private final String emailDomain;

    public PaymentInitiationService(OrderRepository orderRepository, TokenService tokenService,
                                    AuditService auditService, FlutterwaveClient flutterwaveClient,
                                    EntityManager entityManager, Clock clock,
                                    @Value("${kiosq.security.frontend-origin:}") String frontendOrigin,
                                    @Value("${kiosq.flutterwave.order-email-domain:usekiosq.shop}") String emailDomain) {
        this.orderRepository = orderRepository;
        this.tokenService = tokenService;
        this.auditService = auditService;
        this.flutterwaveClient = flutterwaveClient;
        this.entityManager = entityManager;
        this.clock = clock;
        this.frontendOrigin = frontendOrigin == null ? "" : frontendOrigin.replaceAll("/+$", "");
        this.emailDomain = CustomerEmailAlias.validateDomain(emailDomain);
    }

    @Transactional
    public InitiatePaymentResponse initiate(UUID orderId, String token) {
        // Lock and statement timeouts of 15 s, for this transaction only.
        entityManager.createNativeQuery("SET LOCAL lock_timeout = '15s'").executeUpdate();
        entityManager.createNativeQuery("SET LOCAL statement_timeout = '15s'").executeUpdate();

        Order order = orderId == null ? null : orderRepository.findByIdForUpdate(orderId).orElse(null);
        if (order == null || !tokenService.matches(token, order.getAccessTokenHash())) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }

        OrderState state = order.getState();
        if (state == OrderState.EXPIRED
                || (state == OrderState.CREATED && !order.getExpiresAt().isAfter(clock.instant()))) {
            throw new ApiException(ErrorCode.ORDER_EXPIRED);
        }
        if (state != OrderState.CREATED) {
            throw new ApiException(ErrorCode.INVALID_TRANSITION);
        }

        if (order.getCheckoutLink() != null && !order.getCheckoutLink().isBlank()) {
            return new InitiatePaymentResponse(order.getCheckoutLink());
        }

        if (order.getPaymentReference() == null) {
            order.setPaymentReference("KQ-" + UUID.randomUUID());
            auditService.record(order.getId(), ACTION_PAYMENT_INITIATED, state, state, Actor.buyer(),
                    Map.of("totalKobo", order.getTotalKobo()));
        }

        InitiatePaymentRequest request = new InitiatePaymentRequest(
                order.getPaymentReference(),
                order.getTotalKobo(),
                CURRENCY,
                frontendOrigin + "/orders/" + order.getId(),
                order.getBuyerName(),
                order.getBuyerPhone(),
                CustomerEmailAlias.forOrder(order.getId(), emailDomain));

        InitiatePaymentResponse response;
        try {
            response = flutterwaveClient.initiatePayment(request);
        } catch (PaymentInitiationException e) {
            log.warn("Payment initiation failed for order {}", order.getId());
            throw new ApiException(ErrorCode.PAYMENT_INITIATION_UNAVAILABLE);
        }
        if (response == null || response.checkoutLink() == null || response.checkoutLink().isBlank()) {
            throw new ApiException(ErrorCode.PAYMENT_INITIATION_UNAVAILABLE);
        }

        order.setCheckoutLink(response.checkoutLink());
        orderRepository.saveAndFlush(order);
        return new InitiatePaymentResponse(response.checkoutLink());
    }
}
