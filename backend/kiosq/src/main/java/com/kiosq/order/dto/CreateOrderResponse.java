package com.kiosq.order.dto;

import java.time.Instant;
import java.util.UUID;

/** Returned once at creation. The accessToken is never shown again. */
public record CreateOrderResponse(UUID orderId, String accessToken, long totalKobo, Instant expiresAt) {
}
