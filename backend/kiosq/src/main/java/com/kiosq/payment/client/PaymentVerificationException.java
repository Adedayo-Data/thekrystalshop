package com.kiosq.payment.client;

/**
 * Thrown when verifying a Flutterwave payment fails: I/O error, timeout, non-2xx status,
 * unparseable reply or a non-kobo amount. The message never contains secrets or customer data.
 */
public class PaymentVerificationException extends RuntimeException {

    public PaymentVerificationException(String message) {
        super(message);
    }

    public PaymentVerificationException(String message, Throwable cause) {
        super(message, cause);
    }
}
