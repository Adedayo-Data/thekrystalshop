package com.kiosq.order.dto;

/** Body of seller dispatch. The method is a string so a bad value gives VALIDATION_ERROR from the service. */
public record DispatchRequest(String deliveryMethod, String packedPhotoUrl) {
}
