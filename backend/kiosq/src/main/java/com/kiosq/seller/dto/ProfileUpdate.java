package com.kiosq.seller.dto;

/** A validated profile update. {@code bankDetails == null} clears the stored bank details. */
public record ProfileUpdate(String fullName, String storeName, String whatsappPhone, BankDetails bankDetails) {
}
