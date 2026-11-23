package com.kiosq.payment.service;

import com.kiosq.order.entity.OrderState;
import java.util.UUID;

/**
 * Result of {@link PaymentConfirmationService#confirm}. The webhook and the order page map these to their own
 * responses. No outcome carries the PIN.
 */
public sealed interface ConfirmOutcome {

    /** No order has this payment reference. */
    record NotFound() implements ConfirmOutcome {}

    /** This call moved the order from CREATED to PAID. */
    record Confirmed(UUID orderId) implements ConfirmOutcome {}

    /** The order was already past CREATED (or expired or cancelled). Nothing was written for the order state. */
    record AlreadyProcessed(UUID orderId, OrderState state) implements ConfirmOutcome {}

    /** A verified payment arrived for an expired or cancelled order. One flagged audit row exists; state unchanged. */
    record Flagged(UUID orderId, OrderState state) implements ConfirmOutcome {}

    /** Flutterwave reported something other than the expected payment. The order stays CREATED. */
    record NotConfirmed(UUID orderId) implements ConfirmOutcome {}

    /** Flutterwave has no transaction for the reference: the buyer never started paying. The order is unchanged. */
    record NoPaymentFound(UUID orderId) implements ConfirmOutcome {}

    /** Flutterwave could not be reached or gave an unusable answer. The order is unchanged. */
    record Unavailable(UUID orderId) implements ConfirmOutcome {}

    /** The reference belongs to a different order than the one named in the request. Both orders are untouched. */
    record ReferenceInUse() implements ConfirmOutcome {}
}
