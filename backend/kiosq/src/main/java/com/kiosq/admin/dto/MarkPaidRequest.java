package com.kiosq.admin.dto;

/** Body of mark-paid. There is no amount field: the payout always comes from the order. */
public record MarkPaidRequest(String transferReference) {
}
