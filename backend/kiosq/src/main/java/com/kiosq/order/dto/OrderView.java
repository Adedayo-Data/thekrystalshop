package com.kiosq.order.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.kiosq.order.entity.DeliveryMethod;
import com.kiosq.order.entity.OrderState;
import java.time.Instant;
import java.util.UUID;

/**
 * What the buyer sees about an order. {@code deliveryPin} is present only for a valid order token while the order is
 * PAID or DISPATCHED, and is omitted otherwise. There is no floor price and no seller bank detail here.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OrderView(
        UUID orderId,
        OrderState state,
        UUID productId,
        long itemPriceKobo,
        long buyerFeeKobo,
        long totalKobo,
        String buyerName,
        String deliveryAddress,
        DeliveryMethod deliveryMethod,
        Instant createdAt,
        Instant expiresAt,
        Instant paidAt,
        Instant dispatchedAt,
        Instant deliveredAt,
        Instant inspectionDeadline,
        String deliveryPin,
        String productName,
        String productImageUrl,
        String sellerStoreName) {

    /** The shape before product and store details were added. */
    public OrderView(UUID orderId, OrderState state, UUID productId, long itemPriceKobo, long buyerFeeKobo,
                     long totalKobo, String buyerName, String deliveryAddress, DeliveryMethod deliveryMethod,
                     Instant createdAt, Instant expiresAt, Instant paidAt, Instant dispatchedAt,
                     Instant deliveredAt, Instant inspectionDeadline, String deliveryPin) {
        this(orderId, state, productId, itemPriceKobo, buyerFeeKobo, totalKobo, buyerName, deliveryAddress,
                deliveryMethod, createdAt, expiresAt, paidAt, dispatchedAt, deliveredAt, inspectionDeadline,
                deliveryPin, null, null, null);
    }

    /** Hides the PIN from logs and string output. */
    @Override
    public String toString() {
        return "OrderView[orderId=" + orderId + ", state=" + state + "]";
    }
}
