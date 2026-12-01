package com.kiosq.admin.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.UUID;

/** One row of the campaign history. {@code status} is SENDING or COMPLETED. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CampaignView(UUID id, String subject, String status, long recipientCount, long sentCount,
                           long failedCount, long pendingCount, Instant createdAt, Instant completedAt) {
}
