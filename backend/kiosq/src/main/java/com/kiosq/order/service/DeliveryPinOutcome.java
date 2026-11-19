package com.kiosq.order.service;

import com.kiosq.order.dto.DeliverResponse;

/**
 * Result of a PIN entry. A wrong PIN is an outcome, not an exception, so the transaction commits the
 * incremented attempt count. The controller maps {@link WrongPin} to the PIN_INCORRECT error.
 */
public sealed interface DeliveryPinOutcome {

    record Delivered(DeliverResponse response) implements DeliveryPinOutcome {
    }

    record WrongPin(int attemptsLeft, boolean nowLocked) implements DeliveryPinOutcome {
        public String message() {
            return nowLocked
                    ? "Wrong PIN. 0 attempts left. This order is locked and needs admin help."
                    : "Wrong PIN. " + attemptsLeft + (attemptsLeft == 1 ? " attempt left." : " attempts left.");
        }
    }
}
