package com.kiosq.payment.service;

import com.kiosq.payment.client.VerifyResult;

/** Decides whether a Flutterwave verify result confirms an order's payment. Pure, no Spring. */
public final class PaymentVerificationPolicy {

    public static final String EXPECTED_CURRENCY = "NGN";
    private static final String SUCCESS_STATUS = "successful";

    private PaymentVerificationPolicy() {}

    /** Match only for status successful, exact kobo amount, currency NGN and the same reference. */
    public static Verdict check(ExpectedPayment expected, VerifyResult reported) {
        boolean ok = SUCCESS_STATUS.equalsIgnoreCase(reported.status())
                && reported.amountKobo() == expected.totalKobo()
                && EXPECTED_CURRENCY.equals(reported.currency())
                && expected.paymentReference() != null
                && expected.paymentReference().equals(reported.reference());
        if (ok) {
            return new Verdict.Match();
        }
        return new Verdict.Mismatch(
                expected.totalKobo(), EXPECTED_CURRENCY, expected.paymentReference(),
                reported.status(), reported.amountKobo(), reported.currency(), reported.reference());
    }
}
