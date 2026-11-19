package com.kiosq.payment.client;

/** The hosted checkout link returned by Flutterwave. */
public record InitiatePaymentResponse(String checkoutLink) {}
