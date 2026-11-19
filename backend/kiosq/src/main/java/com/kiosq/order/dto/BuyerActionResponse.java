package com.kiosq.order.dto;

import java.util.UUID;

/** Result of a buyer action: the order id and its new state. */
public record BuyerActionResponse(UUID orderId, String state, UUID disputeId) {
}
