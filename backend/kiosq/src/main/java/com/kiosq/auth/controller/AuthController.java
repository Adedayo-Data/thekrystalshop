package com.kiosq.auth.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.kiosq.auth.dto.AdminAuthResponse;
import com.kiosq.auth.dto.SellerAuthResponse;
import com.kiosq.auth.service.AuthService;
import com.kiosq.auth.service.SellerSessionService;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Public auth endpoints. Bodies are read as raw JSON so the service validates every field strictly. */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService auth;
    private final SellerSessionService sessions;
    private final boolean passwordEnabled;

    public AuthController(AuthService auth, SellerSessionService sessions,
                          @Value("${kiosq.auth.password-enabled:true}") boolean passwordEnabled) {
        this.auth = auth;
        this.sessions = sessions;
        this.passwordEnabled = passwordEnabled;
    }

    @PostMapping(value = "/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public SellerAuthResponse register(@RequestBody JsonNode body, HttpServletRequest request,
                                       HttpServletResponse response) {
        requirePasswordLogin();
        SellerAuthResponse result = auth.register(body);
        sessions.attachCookie(result.profile().id(), request, response);
        return result;
    }

    @PostMapping(value = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    public SellerAuthResponse login(@RequestBody JsonNode body, HttpServletRequest request,
                                    HttpServletResponse response) {
        requirePasswordLogin();
        SellerAuthResponse result = auth.loginSeller(body);
        sessions.attachCookie(result.profile().id(), request, response);
        return result;
    }

    /** Password sign-in and sign-up are being retired. When switched off they answer as if the path did not exist. */
    private void requirePasswordLogin() {
        if (!passwordEnabled) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
    }

    @PostMapping(value = "/admin/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    public AdminAuthResponse adminLogin(@RequestBody JsonNode body) {
        return auth.loginAdmin(body);
    }
}
