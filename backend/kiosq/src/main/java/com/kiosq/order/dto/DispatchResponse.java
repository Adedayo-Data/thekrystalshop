package com.kiosq.order.dto;

import java.time.Instant;
import java.util.UUID;

public record DispatchResponse(UUID orderId, String state, String deliveryMethod, Instant dispatchedAt) {
}
