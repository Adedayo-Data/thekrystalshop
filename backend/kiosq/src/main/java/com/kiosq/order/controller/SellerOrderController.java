package com.kiosq.order.controller;

import com.kiosq.auth.SellerPrincipal;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.order.dto.DeliverRequest;
import com.kiosq.order.dto.DeliverResponse;
import com.kiosq.order.dto.DispatchRequest;
import com.kiosq.order.dto.DispatchResponse;
import com.kiosq.order.service.DeliveryPinOutcome;
import com.kiosq.order.service.DeliveryPinService;
import com.kiosq.order.service.SellerOrderService;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/seller/orders")
public class SellerOrderController {

    private final SellerOrderService service;
    private final DeliveryPinService deliveryPinService;

    public SellerOrderController(SellerOrderService service, DeliveryPinService deliveryPinService) {
        this.service = service;
        this.deliveryPinService = deliveryPinService;
    }

    @PostMapping("/{id}/dispatch")
    public DispatchResponse dispatch(@AuthenticationPrincipal SellerPrincipal seller,
                                     @PathVariable UUID id,
                                     @RequestBody DispatchRequest request) {
        return service.dispatch(seller, id, request);
    }
    @PostMapping("/{id}/deliver")
    public DeliverResponse deliver(@AuthenticationPrincipal SellerPrincipal seller,
                                   @PathVariable UUID id,
                                   @RequestBody DeliverRequest request) {
        // The service commits the attempt count and returns an outcome; the error is raised here, after commit.
        DeliveryPinOutcome outcome = deliveryPinService.deliver(seller, id, request);
        return switch (outcome) {
            case DeliveryPinOutcome.Delivered d -> d.response();
            case DeliveryPinOutcome.WrongPin w -> throw new ApiException(ErrorCode.PIN_INCORRECT, w.message());
        };
    }
}
