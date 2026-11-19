package com.kiosq.notify;

import com.kiosq.order.entity.Order;

/** Sends messages to buyers. The beta only has a stub; a real provider can be added later. */
public interface Notifier {

    /**
     * Asks the buyer to confirm that everything is fine with the order. Throws a runtime exception when the
     * message could not be sent. The caller counts a failed attempt like a successful one.
     */
    void requestConfirmation(Order order);
}
