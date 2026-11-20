package com.kiosq.auth.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.kiosq.auth.dto.AdminAuthResponse;
import com.kiosq.auth.dto.SellerAuthResponse;
import com.kiosq.auth.service.AuthService;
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

    public AuthController(AuthService auth) {
        this.auth = auth;
    }

    @PostMapping(value = "/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public SellerAuthResponse register(@RequestBody JsonNode body) {
        return auth.register(body);
    }

    @PostMapping(value = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    public SellerAuthResponse login(@RequestBody JsonNode body) {
        return auth.loginSeller(body);
    }

    @PostMapping(value = "/admin/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    public AdminAuthResponse adminLogin(@RequestBody JsonNode body) {
        return auth.loginAdmin(body);
    }
}
