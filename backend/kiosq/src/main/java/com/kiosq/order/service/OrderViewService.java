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
import com.kiosq.order.dto.ProductStoreInfo;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Builds the buyer's order view. For a CREATED order that has a payment reference it first checks the payment
 * with Flutterwave, because the free server may have slept through the webhook. It never fails because of that
 * check: an unpaid order still returns its details, with a {@code paymentCheck} hint for the page.
 */
@Service
public class OrderViewService {

    private final OrderRepository orderRepository;
    private final TokenService tokenService;
    private final PaymentConfirmationService confirmationService;
    private final PinService pinService;

    private final ProductStoreLookup productStoreLookup;

    @Autowired
    public OrderViewService(OrderRepository orderRepository, TokenService tokenService,
                            PaymentConfirmationService confirmationService, PinService pinService,
                            ProductStoreLookup productStoreLookup) {
        this.orderRepository = orderRepository;
        this.tokenService = tokenService;
        this.confirmationService = confirmationService;
        this.pinService = pinService;
        this.productStoreLookup = productStoreLookup;
    }

    public OrderViewService(OrderRepository orderRepository, TokenService tokenService,
                            PaymentConfirmationService confirmationService, PinService pinService) {
        this(orderRepository, tokenService, confirmationService, pinService, id -> Optional.empty());
    }

    public OrderView view(UUID orderId, String token) {
        Order order = orderId == null ? null : orderRepository.findById(orderId).orElse(null);
        // Unknown order and bad token look the same, so ids cannot be probed.
        if (order == null || !tokenService.matches(token, order.getAccessTokenHash())) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }

        String paymentCheck = null;
        if (order.getState() == OrderState.CREATED) {
            paymentCheck = "NOT_PAID";
            if (order.getPaymentReference() != null) {
                ConfirmOutcome outcome = confirmationService.confirmForOrder(
                        order.getId(), order.getPaymentReference(), PaymentConfirmationService.Source.ORDER_PAGE);
                switch (outcome) {
                    // The buyer may have paid and we could not tell, so the page asks them to check again.
                    case ConfirmOutcome.Unavailable u -> paymentCheck = "UNKNOWN";
                    case ConfirmOutcome.NotConfirmed n -> paymentCheck = "UNKNOWN";
                    case ConfirmOutcome.NoPaymentFound n -> paymentCheck = "NOT_PAID";
                    case ConfirmOutcome.ReferenceInUse r -> throw new ApiException(ErrorCode.PAYMENT_REFERENCE_IN_USE);
                    case ConfirmOutcome.NotFound nf -> throw new ApiException(ErrorCode.NOT_FOUND);
                    default -> paymentCheck = null;
                }
                order = orderRepository.findById(orderId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
                if (order.getState() != OrderState.CREATED) {
                    paymentCheck = null;
                }
            }
        }
        return toView(order, paymentCheck);
    }

    private OrderView toView(Order order, String paymentCheck) {
        OrderState state = order.getState();
        String pin = (state == OrderState.PAID || state == OrderState.DISPATCHED) && order.hasPin()
                ? pinService.revealToBuyer(order)
                : null;
        ProductStoreInfo info = productStoreLookup.find(order.getProductId()).orElse(null);
        return new OrderView(order.getId(), state, order.getProductId(), order.getItemPriceKobo(),
                order.getBuyerFeeKobo(), order.getTotalKobo(), order.getBuyerName(), order.getDeliveryAddress(),
                order.getDeliveryMethod(), order.getCreatedAt(), order.getExpiresAt(), order.getPaidAt(),
                order.getDispatchedAt(), order.getDeliveredAt(), order.getInspectionDeadline(), pin,
                info == null ? null : info.productName(),
                info == null ? null : info.productImageUrl(),
                info == null ? null : info.sellerStoreName(),
                paymentCheck);
    }
}
