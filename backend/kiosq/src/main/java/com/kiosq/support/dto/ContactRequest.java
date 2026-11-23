package com.kiosq.support.dto;

/** Body of POST /api/v1/contact. {@code website} is a hidden field that real visitors leave empty. */
public record ContactRequest(String name, String contact, String orderId, String message, String website) {
}
