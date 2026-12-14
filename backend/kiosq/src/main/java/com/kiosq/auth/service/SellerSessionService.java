package com.kiosq.auth.service;

import com.kiosq.auth.dto.SellerAuthResponse;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.seller.dto.SellerProfile;
import com.kiosq.seller.entity.Seller;
import com.kiosq.seller.repository.SellerRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Ties the pieces of a seller session together: the short access token in the response body and the refresh cookie.
 * Every seller sign-in path (code, Google, password) ends in {@link #start}, and the app keeps the seller signed in
 * through {@link #refresh}.
 */
@Service
public class SellerSessionService {

    static final String SESSION_ENDED = "Please sign in again.";

    private final JwtIssuer jwt;
    private final RefreshTokenService refreshTokens;
    private final RefreshCookie cookie;
    private final OriginGuard origin;
    private final SellerRepository sellers;

    public SellerSessionService(JwtIssuer jwt, RefreshTokenService refreshTokens, RefreshCookie cookie,
                                OriginGuard origin, SellerRepository sellers) {
        this.jwt = jwt;
        this.refreshTokens = refreshTokens;
        this.cookie = cookie;
        this.origin = origin;
        this.sellers = sellers;
    }

    /** Starts a new session: sets the refresh cookie and returns the access token and the profile. */
    public SellerAuthResponse start(Seller seller, HttpServletRequest request, HttpServletResponse response) {
        cookie.set(response, refreshTokens.startFamily(seller.getId(), request.getHeader("User-Agent")));
        return body(seller);
    }

    /** For sign-in paths that already built their own body: only adds the refresh cookie. */
    public void attachCookie(UUID sellerId, HttpServletRequest request, HttpServletResponse response) {
        cookie.set(response, refreshTokens.startFamily(sellerId, request.getHeader("User-Agent")));
    }

    /**
     * Exchanges the cookie for a new access token and a new cookie. On any failure the cookie is cleared and the
     * answer is 401, so the app goes to the sign-in page.
     */
    public SellerAuthResponse refresh(HttpServletRequest request, HttpServletResponse response) {
        origin.require(request);
        RefreshTokenService.Rotated rotated =
                refreshTokens.rotate(cookie.read(request), request.getHeader("User-Agent")).orElse(null);
        Seller seller = rotated == null ? null : sellers.findById(rotated.sellerId()).orElse(null);
        if (seller == null) {
            cookie.clear(response);
            throw new ApiException(ErrorCode.UNAUTHORIZED, SESSION_ENDED);
        }
        cookie.set(response, rotated.rawToken());
        return body(seller);
    }

    /** Signs this device out. Safe to call again, and always clears the cookie. */
    public void logout(HttpServletRequest request, HttpServletResponse response) {
        origin.require(request);
        refreshTokens.revokeFamilyOf(cookie.read(request));
        cookie.clear(response);
    }

    /** Signs the seller out of every device. */
    public void logoutAll(UUID sellerId, HttpServletResponse response) {
        refreshTokens.revokeAll(sellerId);
        cookie.clear(response);
    }

    private SellerAuthResponse body(Seller seller) {
        JwtIssuer.Issued issued = jwt.issueWithExpiry(seller.getId(), JwtIssuer.Role.SELLER);
        return SellerAuthResponse.of(issued.token(), issued.expiresAt(), SellerProfile.from(seller));
    }
}
