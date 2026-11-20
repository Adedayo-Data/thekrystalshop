package com.kiosq.order.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.kiosq.order.entity.DeliveryMethod;
import com.kiosq.order.entity.OrderState;
import java.time.Instant;
import java.util.UUID;

/** The seller's view of one paid order. No PIN, attempt count, token, payment reference, fee or floor price component exists. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SellerOrderDetail(UUID orderId, UUID productId, String productName, OrderState state, long totalKobo,
                                String buyerName, Instant createdAt, Instant paidAt, Instant dispatchedAt,
                                Instant deliveredAt, String buyerPhone, String deliveryAddress,
                                DeliveryMethod deliveryMethod, Instant inspectionDeadline, String productImageUrl,
                                long payoutKobo, boolean pinLocked) {
}
