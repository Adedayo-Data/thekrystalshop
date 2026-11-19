package com.kiosq.payment.service;

import com.kiosq.payment.client.VerifyResult;
import net.jqwik.api.*;

import static org.junit.jupiter.api.Assertions.*;

class PaymentVerificationPolicyPropertyTest {

    // Feature: order-lifecycle-escrow, Property 7: Payment is accepted only on an exact verified match
    // **Validates: Requirements 6.2, 6.3, 6.4, 16.5**
    @Property(tries = 500)
    void acceptedOnlyOnExactMatch(
            @ForAll("totals") long total,
            @ForAll("statuses") String status,
            @ForAll("deltas") long delta,
            @ForAll("currencies") String currency,
            @ForAll("refSuffixes") String reportedSuffix) {
        String ref = "kq-ref-abc";
        long amount = total + delta;
        String reportedRef = ref + reportedSuffix;
        boolean exact = status.equals("successful") && delta == 0 && currency.equals("NGN") && reportedSuffix.isEmpty();

        Verdict v = PaymentVerificationPolicy.check(new ExpectedPayment(total, ref),
                new VerifyResult(status, amount, currency, reportedRef));

        assertEquals(exact, v instanceof Verdict.Match);
    }

    // Feature: order-lifecycle-escrow, Property 7: a 1 kobo difference is always rejected
    // **Validates: Requirements 6.3, 16.5**
    @Property(tries = 500)
    void oneKoboDifferenceIsRejected(@ForAll("totals") long total, @ForAll boolean over) {
        long amount = over ? total + 1 : total - 1;
        Verdict v = PaymentVerificationPolicy.check(new ExpectedPayment(total, "kq-ref-abc"),
                new VerifyResult("successful", amount, "NGN", "kq-ref-abc"));
        assertInstanceOf(Verdict.Mismatch.class, v);
    }

    @Provide
    Arbitrary<Long> totals() {
        return Arbitraries.longs().between(100L, 5_000_000_000L);
    }

    @Provide
    Arbitrary<String> statuses() {
        return Arbitraries.of("successful", "successful", "successful", "failed", "pending", "cancelled", "");
    }

    @Provide
    Arbitrary<Long> deltas() {
        return Arbitraries.of(0L, 0L, 0L, 1L, -1L, 100L, -100L);
    }

    @Provide
    Arbitrary<String> currencies() {
        return Arbitraries.of("NGN", "NGN", "NGN", "USD", "GHS", "ngn", "");
    }

    @Provide
    Arbitrary<String> refSuffixes() {
        return Arbitraries.of("", "", "", "x", "-2");
    }
}
