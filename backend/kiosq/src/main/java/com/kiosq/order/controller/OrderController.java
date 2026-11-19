package com.kiosq.order.controller;

import com.kiosq.order.dto.CreateOrderRequest;
import com.kiosq.order.dto.CreateOrderResponse;
import com.kiosq.order.dto.OrderView;
import com.kiosq.order.service.OrderService;
import com.kiosq.order.service.OrderViewService;
import com.kiosq.order.service.TokenService;
import java.util.UUID;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/orders")
public class OrderController {

    private final OrderService orderService;
    private final OrderViewService orderViewService;

    public OrderController(OrderService orderService, OrderViewService orderViewService) {
        this.orderService = orderService;
        this.orderViewService = orderViewService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CreateOrderResponse create(@Valid @RequestBody CreateOrderRequest request) {
        return orderService.create(request);
    }

    @GetMapping("/{id}")
    public OrderView view(@PathVariable("id") UUID id,
                          @RequestHeader(value = TokenService.HEADER, required = false) String token) {
        return orderViewService.view(id, token);
    }
}
