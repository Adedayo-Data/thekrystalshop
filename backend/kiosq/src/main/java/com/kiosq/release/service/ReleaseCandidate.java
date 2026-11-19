package com.kiosq.release.service;

import com.kiosq.order.entity.OrderState;
import java.time.Instant;

/** Plain snapshot of the order fields that {@link ReleasePolicy} needs. */
public record ReleaseCandidate(
        OrderState state,
        Instant inspectionDeadline,
        int confirmRequestCount,
        Instant lastConfirmRequestAt) {
}
