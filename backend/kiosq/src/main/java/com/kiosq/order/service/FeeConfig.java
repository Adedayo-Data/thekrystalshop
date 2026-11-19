package com.kiosq.order.service;

/** Fee settings in basis points (0 to 10,000) and kobo. Beta defaults are all 0. */
public record FeeConfig(int buyerFeeBps, int sellerFeeBps, long minFeeKobo) {}
