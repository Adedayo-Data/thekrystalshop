package com.kiosq.order.service;

import java.util.Map;

/** Extra facts recorded in the audit row of a transition. Must never hold a PIN, key, token or secret. */
public record TransitionDetails(Map<String, ?> audit) {

    private static final TransitionDetails NONE = new TransitionDetails(Map.of());

    public TransitionDetails {
        audit = audit == null ? Map.of() : Map.copyOf(audit);
    }

    public static TransitionDetails none() {
        return NONE;
    }

    public static TransitionDetails of(Map<String, ?> audit) {
        return new TransitionDetails(audit);
    }
}
