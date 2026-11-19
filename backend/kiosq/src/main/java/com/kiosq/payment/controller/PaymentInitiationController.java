package com.kiosq.payment.controller;

import com.kiosq.order.service.TokenService;
import com.kiosq.payment.client.InitiatePaymentResponse;
import com.kiosq.payment.service.PaymentInitiationService;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Starts payment for an order. Reads only the path id and the order token header; no body. */
@RestController
@RequestMapping("/api/v1/orders")
public class PaymentInitiationController {

    private final PaymentInitiationService service;

    public PaymentInitiationController(PaymentInitiationService service) {
        this.service = service;
    }

    @PostMapping("/{id}/pay")
    public InitiatePaymentResponse pay(@PathVariable("id") UUID id,
                                       @RequestHeader(value = TokenService.HEADER, required = false) String token) {
        return service.initiate(id, token);
    }
}
