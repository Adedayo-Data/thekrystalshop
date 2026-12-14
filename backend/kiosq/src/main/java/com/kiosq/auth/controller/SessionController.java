package com.kiosq.auth.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.kiosq.auth.SellerPrincipal;
import com.kiosq.auth.dto.SellerAuthResponse;
import com.kiosq.auth.dto.StepUpResponse;
import com.kiosq.auth.service.OtpAuthService;
import com.kiosq.auth.service.SellerSessionService;
import com.kiosq.auth.service.StepUpTokenService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Seller sign-in with an emailed code, session refresh, sign-out, and the code check before sensitive changes.
 * Bodies are read as raw JSON so the services validate every field strictly.
 */
@RestController
@RequestMapping("/api/v1/auth")
public class SessionController {

    private final OtpAuthService otp;
    private final SellerSessionService sessions;

    public SessionController(OtpAuthService otp, SellerSessionService sessions) {
        this.otp = otp;
        this.sessions = sessions;
    }

    /** Always 202 for a well-formed email, so nobody can learn which emails have accounts. */
    @PostMapping(value = "/otp/request", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> requestCode(@RequestBody JsonNode body) {
        otp.requestLoginCode(body);
        return Map.of();
    }

    @PostMapping(value = "/otp/verify", consumes = MediaType.APPLICATION_JSON_VALUE)
    public SellerAuthResponse verifyCode(@RequestBody JsonNode body, HttpServletRequest request,
                                         HttpServletResponse response) {
        return sessions.start(otp.verifyLoginCode(body), request, response);
    }

    /** Reads the refresh cookie. No body. */
    @PostMapping("/refresh")
    public SellerAuthResponse refresh(HttpServletRequest request, HttpServletResponse response) {
        return sessions.refresh(request, response);
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request, HttpServletResponse response) {
        sessions.logout(request, response);
    }

    /** Seller only (see SecurityConfig). */
    @PostMapping("/logout-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logoutAll(@AuthenticationPrincipal SellerPrincipal seller, HttpServletResponse response) {
        sessions.logoutAll(seller.id(), response);
    }

    /** Seller only. Emails a code to the seller's own address. */
    @PostMapping("/step-up/request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> requestStepUp(@AuthenticationPrincipal SellerPrincipal seller) {
        otp.requestStepUpCode(seller.id());
        return Map.of();
    }

    /** Seller only. Trades the emailed code for a 5 minute pass. */
    @PostMapping(value = "/step-up/verify", consumes = MediaType.APPLICATION_JSON_VALUE)
    public StepUpResponse verifyStepUp(@AuthenticationPrincipal SellerPrincipal seller, @RequestBody JsonNode body) {
        StepUpTokenService.Issued issued = otp.verifyStepUpCode(seller.id(), body);
        return new StepUpResponse(issued.token(), issued.expiresAt());
    }
}
