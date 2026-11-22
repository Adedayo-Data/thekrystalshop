package com.kiosq.seller.dto;

import com.kiosq.seller.entity.Seller;
import java.time.Instant;
import java.util.UUID;

/**
 * The seller's own profile. Deliberately no {@code @JsonInclude(NON_NULL)}: unset bank fields are returned as
 * {@code null}. There is no password hash component.
 */
public record SellerProfile(UUID id, String email, String fullName, String storeName, String whatsappPhone,
                            String bankName, String accountNumber, String accountName, Instant createdAt,
                            String storeSlug) {
    /** Without a slug, for callers that only have the older fields. */
    public SellerProfile(UUID id, String email, String fullName, String storeName, String whatsappPhone,
                         String bankName, String accountNumber, String accountName, Instant createdAt) {
        this(id, email, fullName, storeName, whatsappPhone, bankName, accountNumber, accountName, createdAt, null);
    }


    public static SellerProfile from(Seller s) {
        return new SellerProfile(s.getId(), s.getEmail(), s.getDisplayName(), s.getStoreName(),
                s.getWhatsappPhone(), s.getBankName(), s.getAccountNumber(), s.getAccountName(), s.getCreatedAt(),
                s.getStoreSlug());
    }
}
