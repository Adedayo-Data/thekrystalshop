package com.kiosq.payment.client;

/** Port to Flutterwave v3. Real and stub implementations share this contract. */
public interface FlutterwaveClient {

    /** Creates a hosted-checkout payment. Throws {@link PaymentInitiationException} on error, timeout or unparseable reply. */
    InitiatePaymentResponse initiatePayment(InitiatePaymentRequest request);

    /** Verifies by payment reference (tx_ref). Throws {@link PaymentVerificationException} on error, timeout or unparseable reply. */
    VerifyResult verify(String paymentReference);
}
