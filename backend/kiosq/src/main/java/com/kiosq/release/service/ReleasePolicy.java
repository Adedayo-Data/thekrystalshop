package com.kiosq.release.service;

import com.kiosq.order.entity.OrderState;
import java.time.Instant;

/** Pure rule that decides what to do with a DELIVERED order once its inspection window has ended. */
public final class ReleasePolicy {

    public enum Action { NONE, REQUEST_CONFIRMATION, RELEASE }

    private ReleasePolicy() {
    }

    public static Action decide(ReleaseCandidate o, Instant now, ReleaseConfig cfg) {
        if (o.state() != OrderState.DELIVERED || o.inspectionDeadline() == null) {
            return Action.NONE;
        }
        if (!InspectionWindow.isClosed(now, o.inspectionDeadline())) {
            return Action.NONE;
        }
        Instant last = o.lastConfirmRequestAt();
        boolean intervalPassed = last == null || !last.plus(cfg.interval()).isAfter(now);
        if (!intervalPassed) {
            return Action.NONE;
        }
        return o.confirmRequestCount() < cfg.maxRequests()
                ? Action.REQUEST_CONFIRMATION
                : Action.RELEASE;
    }
}
