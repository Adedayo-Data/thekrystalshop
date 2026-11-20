package com.kiosq.seller.dto;

import com.kiosq.seller.entity.Seller;
import java.time.Instant;
import java.util.UUID;

/**
 * The seller's own profile. Deliberately no {@code @JsonInclude(NON_NULL)}: unset bank fields are returned as
 * {@code null}. There is no password hash component.
 */
public record SellerProfile(UUID id, String email, String fullName, String storeName, String whatsappPhone,
                            String bankName, String accountNumber, String accountName, Instant createdAt) {

    public static SellerProfile from(Seller s) {
        return new SellerProfile(s.getId(), s.getEmail(), s.getDisplayName(), s.getStoreName(),
                s.getWhatsappPhone(), s.getBankName(), s.getAccountNumber(), s.getAccountName(), s.getCreatedAt());
    }
}
