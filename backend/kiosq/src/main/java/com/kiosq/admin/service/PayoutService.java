package com.kiosq.admin.service;

import com.kiosq.admin.dto.MarkPaidResponse;
import com.kiosq.admin.dto.PayoutQueueItem;
import com.kiosq.auth.AdminPrincipal;
import com.kiosq.common.Actor;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import com.kiosq.order.repository.OrderRepository;
import com.kiosq.order.service.OrderStateMachine;
import com.kiosq.order.service.TransitionDetails;
import com.kiosq.seller.entity.Seller;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PayoutService {

    static final int MAX_REFERENCE_LENGTH = 100;

    private final OrderRepository orders;
    private final OrderStateMachine stateMachine;

    public PayoutService(OrderRepository orders, OrderStateMachine stateMachine) {
        this.orders = orders;
        this.stateMachine = stateMachine;
    }

    /** RELEASABLE orders with the seller's bank details, oldest releasable_at first. */
    @Transactional(readOnly = true)
    public List<PayoutQueueItem> queue() {
        return orders.findPayoutQueue().stream().map(row -> {
            Order o = row.order();
            Seller s = row.seller();
            return new PayoutQueueItem(o.getId(), payoutOf(o), o.getSellerFeeKobo(),
                    s.getBankName(), s.getAccountNumber(), s.getAccountName(), o.getReleasableAt());
        }).toList();
    }

    @Transactional
    public MarkPaidResponse markPaid(AdminPrincipal admin, UUID orderId, String rawReference) {
        String reference = rawReference == null ? "" : rawReference.trim();
        if (reference.isEmpty() || reference.length() > MAX_REFERENCE_LENGTH) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR,
                    "transferReference must be 1 to 100 characters");
        }
        Order order = orders.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));

        if (order.getState() == OrderState.PAID_OUT) {
            if (reference.equals(order.getPayoutReference())) {
                return toResponse(order);
            }
            throw new ApiException(ErrorCode.TRANSFER_REFERENCE_CONFLICT);
        }
        if (order.getState() != OrderState.RELEASABLE) {
            throw new ApiException(ErrorCode.INVALID_TRANSITION);
        }

        order.setPayoutReference(reference);
        order.setPaidOutBy(admin.id());
        stateMachine.transition(order, OrderState.PAID_OUT, Actor.admin(admin.id()),
                TransitionDetails.of(Map.of("transferReference", reference,
                        "payoutKobo", payoutOf(order))));
        return toResponse(order);
    }

    private static long payoutOf(Order o) {
        return o.getItemPriceKobo() - o.getSellerFeeKobo();
    }

    private static MarkPaidResponse toResponse(Order o) {
        return new MarkPaidResponse(o.getId(), o.getState().name(), payoutOf(o), o.getSellerFeeKobo(),
                o.getPayoutReference(), o.getPaidOutAt());
    }
}
