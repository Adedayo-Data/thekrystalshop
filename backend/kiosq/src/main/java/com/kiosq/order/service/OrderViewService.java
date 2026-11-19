package com.kiosq.order.service;

import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.order.dto.OrderView;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import com.kiosq.order.repository.OrderRepository;
import com.kiosq.payment.service.ConfirmOutcome;
import com.kiosq.payment.service.PaymentConfirmationService;
import com.kiosq.security.crypto.PinService;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Builds the buyer's order view. For a CREATED order that has a payment reference it first checks the payment
 * with Flutterwave, because the free server may have slept through the webhook.
 */
@Service
public class OrderViewService {

    private final OrderRepository orderRepository;
    private final TokenService tokenService;
    private final PaymentConfirmationService confirmationService;
    private final PinService pinService;

    public OrderViewService(OrderRepository orderRepository, TokenService tokenService,
                            PaymentConfirmationService confirmationService, PinService pinService) {
        this.orderRepository = orderRepository;
        this.tokenService = tokenService;
        this.confirmationService = confirmationService;
        this.pinService = pinService;
    }

    public OrderView view(UUID orderId, String token) {
        Order order = orderId == null ? null : orderRepository.findById(orderId).orElse(null);
        // Unknown order and bad token look the same, so ids cannot be probed.
        if (order == null || !tokenService.matches(token, order.getAccessTokenHash())) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }

        if (order.getState() == OrderState.CREATED && order.getPaymentReference() != null) {
            ConfirmOutcome outcome = confirmationService.confirmForOrder(
                    order.getId(), order.getPaymentReference(), PaymentConfirmationService.Source.ORDER_PAGE);
            switch (outcome) {
                case ConfirmOutcome.Unavailable u -> throw new ApiException(ErrorCode.PAYMENT_VERIFICATION_UNAVAILABLE);
                case ConfirmOutcome.NotConfirmed n -> throw new ApiException(ErrorCode.PAYMENT_NOT_CONFIRMED);
                case ConfirmOutcome.ReferenceInUse r -> throw new ApiException(ErrorCode.PAYMENT_REFERENCE_IN_USE);
                case ConfirmOutcome.NotFound nf -> throw new ApiException(ErrorCode.NOT_FOUND);
                default -> { }
            }
            order = orderRepository.findById(orderId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        }
        return toView(order);
    }

    private OrderView toView(Order order) {
        OrderState state = order.getState();
        String pin = (state == OrderState.PAID || state == OrderState.DISPATCHED) && order.hasPin()
                ? pinService.revealToBuyer(order)
                : null;
        return new OrderView(order.getId(), state, order.getProductId(), order.getItemPriceKobo(),
                order.getBuyerFeeKobo(), order.getTotalKobo(), order.getBuyerName(), order.getDeliveryAddress(),
                order.getDeliveryMethod(), order.getCreatedAt(), order.getExpiresAt(), order.getPaidAt(),
                order.getDispatchedAt(), order.getDeliveredAt(), order.getInspectionDeadline(), pin);
    }
}
