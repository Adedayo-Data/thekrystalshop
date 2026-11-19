package com.kiosq.payment.service;

import com.kiosq.payment.client.VerifyResult;
import net.jqwik.api.*;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PaymentVerificationPolicyTest {

    private static final ExpectedPayment EXPECTED = new ExpectedPayment(500_000L, "kq-ref-1");

    @Test
    void exactMatchIsAccepted() {
        assertInstanceOf(Verdict.Match.class,
                PaymentVerificationPolicy.check(EXPECTED, new VerifyResult("successful", 500_000L, "NGN", "kq-ref-1")));
    }

    @Test
    void mismatchCarriesExpectedAndReportedValues() {
        Verdict v = PaymentVerificationPolicy.check(EXPECTED, new VerifyResult("successful", 499_999L, "NGN", "kq-ref-1"));
        Verdict.Mismatch m = assertInstanceOf(Verdict.Mismatch.class, v);
        assertEquals(500_000L, m.expectedAmountKobo());
        assertEquals(499_999L, m.reportedAmountKobo());
        assertEquals("kq-ref-1", m.expectedReference());
    }

    // Feature: order-lifecycle-escrow, Property 7: Payment is accepted only on an exact verified match
    // **Validates: Requirements 6.2, 6.3, 6.4**
    @Property(tries = 1000)
    void matchIffAllFieldsExact(
            @ForAll("statuses") String status,
            @ForAll("amounts") long amount,
            @ForAll("currencies") String currency,
            @ForAll("refs") String ref) {
        boolean expectedMatch = status.equalsIgnoreCase("successful") && amount == 500_000L
                && currency.equals("NGN") && ref.equals("kq-ref-1");
        Verdict v = PaymentVerificationPolicy.check(EXPECTED, new VerifyResult(status, amount, currency, ref));
        assertEquals(expectedMatch, v instanceof Verdict.Match);
    }

    @Provide
    Arbitrary<String> statuses() {
        return Arbitraries.of("successful", "SUCCESSFUL", "failed", "pending", "cancelled", "");
    }

    @Provide
    Arbitrary<Long> amounts() {
        return Arbitraries.oneOf(Arbitraries.of(500_000L, 500_000L, 500_000L), Arbitraries.longs().between(0, 1_000_000L));
    }

    @Provide
    Arbitrary<String> currencies() {
        return Arbitraries.of("NGN", "NGN", "USD", "ngn", "GHS");
    }

    @Provide
    Arbitrary<String> refs() {
        return Arbitraries.of("kq-ref-1", "kq-ref-1", "kq-ref-2", "KQ-REF-1", "");
    }
}
