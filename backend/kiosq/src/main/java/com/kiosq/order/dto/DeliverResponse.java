package com.kiosq.order.dto;

import java.time.Instant;
import java.util.UUID;

public record DeliverResponse(UUID orderId, String state, Instant deliveredAt, Instant inspectionDeadline) {
}
