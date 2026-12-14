package com.kiosq.common;

/** A business rejection. The message is plain English and must not carry SQL, class names, paths or secrets. */
public class ApiException extends RuntimeException {

    private final ErrorCode code;

    public ApiException(ErrorCode code) {
        this(code, defaultMessage(code));
    }

    public ApiException(ErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    public ErrorCode getCode() {
        return code;
    }

    public int httpStatus() {
        return code.httpStatus();
    }

    public ErrorResponse toResponse() {
        return ErrorResponse.of(code, getMessage());
    }

    private static String defaultMessage(ErrorCode code) {
        return switch (code) {
            case VALIDATION_ERROR -> "The request is not valid.";
            case ORDER_LIMIT_EXCEEDED -> "This order is above the maximum order value.";
            case PRODUCT_NOT_FOUND -> "This product is not available.";
            case INVALID_FEE_CONFIGURATION -> "Fees are not set up correctly.";
            case INVALID_TRANSITION -> "This action is not allowed for the order in its current state.";
            case CONFLICT -> "The order was changed by another request. Please try again.";
            case FORBIDDEN -> "You are not allowed to do this.";
            case UNAUTHORIZED -> "Please log in to continue.";
            case STEP_UP_REQUIRED -> "Confirm it is you with a code from your email before changing this.";
            case NOT_FOUND -> "We could not find what you asked for.";
            case ORDER_EXPIRED -> "This order has expired.";
            case PAYMENT_INITIATION_UNAVAILABLE -> "Payment cannot be started right now. Please try again shortly.";
            case PAYMENT_VERIFICATION_UNAVAILABLE -> "We could not check the payment right now. Please try again shortly.";
            case PAYMENT_NOT_CONFIRMED -> "The payment could not be confirmed.";
            case PAYMENT_REFERENCE_IN_USE -> "This payment reference belongs to another order.";
            case PIN_INCORRECT -> "Wrong PIN.";
            case ORDER_LOCKED -> "This order is locked. Contact support.";
            case PHOTOS_REQUIRED -> "Please add at least one photo.";
            case INSPECTION_WINDOW_CLOSED -> "The inspection window has closed.";
            case TRANSFER_REFERENCE_CONFLICT -> "This order was already paid out with a different transfer reference.";
            case DISPUTE_ALREADY_RESOLVED -> "This dispute was already resolved.";
            case PRODUCT_LIMIT_EXCEEDED -> "You can have at most 20 products. Delete one to add another.";
            case RATE_LIMITED -> "Too many tries, wait a minute.";
            case INTERNAL_ERROR -> "Something went wrong. Please try again.";
        };
    }
}
