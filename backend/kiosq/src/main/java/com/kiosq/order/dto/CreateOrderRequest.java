package com.kiosq.order.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/** Buyer's order request. It declares no price, fee, state or email field, so none can be sent. */
public record CreateOrderRequest(
        @NotNull(message = "productId is required") UUID productId,
        @NotBlank(message = "buyerName must be 1 to 100 characters")
        @Size(max = 100, message = "buyerName must be 1 to 100 characters") String buyerName,
        @NotBlank(message = "buyerPhone must be a Nigerian phone number")
        @Size(max = 30, message = "buyerPhone must be a Nigerian phone number") String buyerPhone,
        @NotBlank(message = "deliveryAddress must be 1 to 300 characters")
        @Size(max = 300, message = "deliveryAddress must be 1 to 300 characters") String deliveryAddress) {
}
