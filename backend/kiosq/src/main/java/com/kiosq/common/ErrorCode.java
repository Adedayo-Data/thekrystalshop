package com.kiosq.common;

/** Every API error code with the HTTP status it is returned with. */
public enum ErrorCode {
    VALIDATION_ERROR(400),
    ORDER_LIMIT_EXCEEDED(422),
    PRODUCT_NOT_FOUND(404),
    INVALID_FEE_CONFIGURATION(500),
    INVALID_TRANSITION(409),
    CONFLICT(409),
    FORBIDDEN(403),
    UNAUTHORIZED(401),
    STEP_UP_REQUIRED(403),
    NOT_FOUND(404),
    ORDER_EXPIRED(410),
    PAYMENT_INITIATION_UNAVAILABLE(503),
    PAYMENT_VERIFICATION_UNAVAILABLE(503),
    PAYMENT_NOT_CONFIRMED(409),
    PAYMENT_REFERENCE_IN_USE(409),
    PIN_INCORRECT(422),
    ORDER_LOCKED(423),
    PHOTOS_REQUIRED(400),
    INSPECTION_WINDOW_CLOSED(409),
    TRANSFER_REFERENCE_CONFLICT(409),
    DISPUTE_ALREADY_RESOLVED(409),
    PRODUCT_LIMIT_EXCEEDED(422),
    RATE_LIMITED(429),
    INTERNAL_ERROR(500);

    private final int httpStatus;

    ErrorCode(int httpStatus) {
        this.httpStatus = httpStatus;
    }

    public int httpStatus() {
        return httpStatus;
    }
}
