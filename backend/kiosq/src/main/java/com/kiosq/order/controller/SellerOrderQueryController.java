package com.kiosq.order.controller;

import com.kiosq.auth.SellerPrincipal;
import com.kiosq.order.dto.SellerOrderDetail;
import com.kiosq.order.dto.SellerOrderSummary;
import com.kiosq.order.service.SellerOrderQueryService;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Read-only seller order queries. The seller id always comes from the JWT principal. */
@RestController
@RequestMapping("/api/v1/seller/orders")
public class SellerOrderQueryController {

    private final SellerOrderQueryService service;

    public SellerOrderQueryController(SellerOrderQueryService service) {
        this.service = service;
    }

    @GetMapping
    public List<SellerOrderSummary> list(@AuthenticationPrincipal SellerPrincipal seller) {
        return service.list(seller.id());
    }

    /** The id is a raw string so the service gives a malformed id the same NOT_FOUND as a missing one. */
    @GetMapping("/{id}")
    public SellerOrderDetail detail(@AuthenticationPrincipal SellerPrincipal seller, @PathVariable String id) {
        return service.detail(seller.id(), id);
    }
}
