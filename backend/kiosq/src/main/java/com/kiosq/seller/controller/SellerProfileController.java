package com.kiosq.seller.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.kiosq.auth.SellerPrincipal;
import com.kiosq.seller.dto.SellerProfile;
import com.kiosq.seller.service.SellerProfileService;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in seller's profile. The seller id comes only from the JWT. */
@RestController
@RequestMapping("/api/v1/seller/profile")
public class SellerProfileController {

    private final SellerProfileService service;

    public SellerProfileController(SellerProfileService service) {
        this.service = service;
    }

    @GetMapping
    public SellerProfile get(@AuthenticationPrincipal SellerPrincipal seller) {
        return service.get(seller.id());
    }

    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public SellerProfile update(@AuthenticationPrincipal SellerPrincipal seller, @RequestBody JsonNode body,
                                @RequestHeader(value = "X-Step-Up-Token", required = false) String stepUpToken) {
        return service.update(seller.id(), body, stepUpToken);
    }
}
