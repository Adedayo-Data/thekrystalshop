package com.kiosq.order.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.kiosq.order.entity.OrderState;
import java.time.Instant;
import java.util.UUID;

/** One row of the seller's order list. {@code productImageUrl} is the product photo (omitted when null). No PIN, token, payment reference, fee or floor price component exists. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SellerOrderSummary(UUID orderId, UUID productId, String productName, OrderState state, long totalKobo,
                                 String buyerName, Instant createdAt, Instant paidAt, Instant dispatchedAt,
                                 Instant deliveredAt, String productImageUrl) {
}
