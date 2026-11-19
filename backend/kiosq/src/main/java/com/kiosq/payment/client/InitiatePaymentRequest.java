package com.kiosq.payment.client;

/** Values sent to Flutterwave to start a hosted checkout. All come from the stored order. */
public record InitiatePaymentRequest(
        String paymentReference,
        long totalKobo,
        String currency,
        String redirectUrl,
        String customerName,
        String customerPhone,
        String customerEmail) {}
