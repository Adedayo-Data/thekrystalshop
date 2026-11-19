package com.kiosq.payment.service;

/** What an order expects to be paid: total in kobo and its payment reference. */
public record ExpectedPayment(long totalKobo, String paymentReference) {}
