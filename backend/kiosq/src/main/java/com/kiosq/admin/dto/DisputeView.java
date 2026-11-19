package com.kiosq.admin.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** One dispute as the admin sees it. */
public record DisputeView(
        UUID id,
        UUID orderId,
        String reason,
        String note,
        List<String> photoUrls,
        String status,
        String refundTransferReference,
        Instant createdAt,
        Instant resolvedAt) {
}
