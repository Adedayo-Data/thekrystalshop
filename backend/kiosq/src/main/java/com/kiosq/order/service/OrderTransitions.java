package com.kiosq.order.service;

import com.kiosq.order.entity.OrderState;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import static com.kiosq.order.entity.OrderState.*;

/** The single table of allowed order state transitions. Pure, no Spring. */
public final class OrderTransitions {

    private static final Map<OrderState, Set<OrderState>> ALLOWED = new EnumMap<>(OrderState.class);

    static {
        ALLOWED.put(CREATED, EnumSet.of(PAID, EXPIRED, CANCELLED));
        ALLOWED.put(PAID, EnumSet.of(DISPATCHED));
        ALLOWED.put(DISPATCHED, EnumSet.of(DELIVERED));
        ALLOWED.put(DELIVERED, EnumSet.of(RELEASABLE, DISPUTED));
        ALLOWED.put(DISPUTED, EnumSet.of(REFUNDED, RELEASABLE));
        ALLOWED.put(RELEASABLE, EnumSet.of(PAID_OUT));
        // PAID_OUT, REFUNDED, CANCELLED and EXPIRED are terminal: no entry.
    }

    private OrderTransitions() {
    }

    public static boolean isAllowed(OrderState from, OrderState to) {
        if (from == null || to == null) {
            return false;
        }
        return ALLOWED.getOrDefault(from, Set.of()).contains(to);
    }

    public static boolean isTerminal(OrderState state) {
        return state != null && !ALLOWED.containsKey(state);
    }

    public static Set<OrderState> allowedFrom(OrderState from) {
        return Set.copyOf(ALLOWED.getOrDefault(from, Set.of()));
    }
}
