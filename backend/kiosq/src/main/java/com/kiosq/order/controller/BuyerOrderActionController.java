package com.kiosq.order.controller;

import com.kiosq.order.dto.BuyerActionResponse;
import com.kiosq.order.dto.ReportIssueRequest;
import com.kiosq.order.dto.ReturnRulesResponse;
import com.kiosq.order.service.BuyerActionService;
import com.kiosq.order.service.TokenService;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/orders")
public class BuyerOrderActionController {
    private final BuyerActionService service;

    public BuyerOrderActionController(BuyerActionService service) {
        this.service = service;
    }

    @PostMapping("/{id}/confirm-delivery")
    public BuyerActionResponse confirmDelivery(@PathVariable UUID id,
            @RequestHeader(value = TokenService.HEADER, required = false) String token) {
        return service.confirmDelivery(id, token);
    }

    @PostMapping("/{id}/disputes")
    public BuyerActionResponse reportIssue(@PathVariable UUID id,
            @RequestHeader(value = TokenService.HEADER, required = false) String token,
            @RequestBody(required = false) ReportIssueRequest request) {
        return service.reportIssue(id, token, request);
    }

    @GetMapping("/{id}/return-rules")
    public ReturnRulesResponse returnRules(@PathVariable UUID id,
            @RequestHeader(value = TokenService.HEADER, required = false) String token) {
        return service.returnRules(id, token);
    }
}
