package com.kiosq.payment.client;

/** What Flutterwave's verify endpoint reported for a transaction. Amount is in kobo. */
public record VerifyResult(String status, long amountKobo, String currency, String reference) {}
