package com.kiosq.payment.client;

/**
 * Flutterwave answered that it has no transaction for this reference. For a hosted checkout this means the buyer
 * never started paying, which is different from Flutterwave being unreachable or giving an unusable reply.
 */
public class TransactionNotFoundException extends PaymentVerificationException {

    public TransactionNotFoundException(String message) {
        super(message);
    }
}
