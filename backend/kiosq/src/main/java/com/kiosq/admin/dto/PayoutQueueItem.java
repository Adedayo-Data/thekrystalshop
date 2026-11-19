package com.kiosq.admin.dto;

import java.time.Instant;
import java.util.UUID;

/** One row of the payout queue. */
public record PayoutQueueItem(
        UUID orderId,
        long payoutKobo,
        long sellerFeeKobo,
        String bankName,
        String accountNumber,
        String accountName,
        Instant releasableAt) {
}
