package com.kiosq.seller.dto;

/** Seller dashboard numbers. Kobo amounts and counts only, no buyer data or secrets. */
public record DashboardSummary(long availablePayoutKobo,
                               long lockedInEscrowKobo,
                               long awaitingPinCount,
                               long dealsCompletedCount,
                               long paidOrderCount) {

    /** Same summary with no PAID orders. */
    public DashboardSummary(long availablePayoutKobo, long lockedInEscrowKobo, long awaitingPinCount,
                            long dealsCompletedCount) {
        this(availablePayoutKobo, lockedInEscrowKobo, awaitingPinCount, dealsCompletedCount, 0L);
    }
}
