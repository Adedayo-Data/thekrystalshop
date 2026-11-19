package com.kiosq.payment.service;

/** Result of comparing a verified payment with what the order expects. */
public sealed interface Verdict permits Verdict.Match, Verdict.Mismatch {

    record Match() implements Verdict {}

    /** Carries expected and reported values for the audit row. */
    record Mismatch(
            long expectedAmountKobo,
            String expectedCurrency,
            String expectedReference,
            String reportedStatus,
            long reportedAmountKobo,
            String reportedCurrency,
            String reportedReference) implements Verdict {}
}
