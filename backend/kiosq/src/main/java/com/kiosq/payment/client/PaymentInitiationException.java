package com.kiosq.payment.client;

/**
 * Thrown when creating a Flutterwave hosted payment fails: I/O error, timeout,
 * non-2xx status or an unparseable reply. The message never contains secrets or
 * customer data.
 */
public class PaymentInitiationException extends RuntimeException {

    public PaymentInitiationException(String message) {
        super(message);
    }

    public PaymentInitiationException(String message, Throwable cause) {
        super(message, cause);
    }
}
