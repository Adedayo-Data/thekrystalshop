package com.kiosq.seller.controller;

import com.kiosq.auth.SellerPrincipal;
import com.kiosq.seller.dto.DashboardSummary;
import com.kiosq.seller.service.DashboardService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/seller/dashboard")
public class SellerDashboardController {

    private final DashboardService service;

    public SellerDashboardController(DashboardService service) {
        this.service = service;
    }

    @GetMapping
    public DashboardSummary get(@AuthenticationPrincipal SellerPrincipal seller) {
        return service.summary(seller.id());
    }
}
