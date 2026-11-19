package com.kiosq.order.service;

/** Amounts in kobo. total = itemPrice + buyerFee. payout = itemPrice - sellerFee. */
public record Fees(long itemPrice, long buyerFee, long sellerFee, long total, long payout) {}
