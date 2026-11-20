package com.kiosq.auth.dto;

import com.kiosq.seller.dto.SellerProfile;

/** Returned by register and seller login. */
public record SellerAuthResponse(String token, SellerProfile profile) {

    public static SellerAuthResponse of(String token, SellerProfile profile) {
        return new SellerAuthResponse(token, profile);
    }
}
