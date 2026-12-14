package com.kiosq.auth.dto;

import com.kiosq.seller.dto.SellerProfile;
import java.time.Instant;

/**
 * Returned by every seller sign-in and by refresh. {@code token} is the short-lived access token and
 * {@code expiresAt} is when it stops working (null only on the older password responses that predate it).
 */
public record SellerAuthResponse(String token, Instant expiresAt, SellerProfile profile) {

    public static SellerAuthResponse of(String token, SellerProfile profile) {
        return new SellerAuthResponse(token, null, profile);
    }

    public static SellerAuthResponse of(String token, Instant expiresAt, SellerProfile profile) {
        return new SellerAuthResponse(token, expiresAt, profile);
    }
}
