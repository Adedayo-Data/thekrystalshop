package com.kiosq.seller.dto;

/** Payout bank details. All three are set together or the whole object is absent. */
public record BankDetails(String bankName, String accountNumber, String accountName) {
}
