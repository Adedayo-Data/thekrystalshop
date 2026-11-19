package com.kiosq.admin.dto;

import java.time.Instant;
import java.util.UUID;

/** Result of mark-paid. A repeat with the same reference returns the same values. */
public record MarkPaidResponse(
        UUID orderId,
        String state,
        long payoutKobo,
        long sellerFeeKobo,
        String transferReference,
        Instant paidOutAt) {
}
