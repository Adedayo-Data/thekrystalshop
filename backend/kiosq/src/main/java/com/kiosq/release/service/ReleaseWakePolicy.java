package com.kiosq.release.service;

import java.time.Duration;
import java.time.Instant;

/**
 * Decides whether a scheduled tick must run a full release pass or can skip the database. Pure, so it is tested on
 * its own. A pass runs when any of these is true:
 * <ul>
 *   <li>there has been no successful pass yet (startup, or the last pass threw),</li>
 *   <li>an order was created or changed state since the last pass,</li>
 *   <li>the earliest known due time (an unpaid order expiring, an inspection window ending) has arrived,</li>
 *   <li>the safety interval has passed since the last pass (covers changes made outside the app).</li>
 * </ul>
 */
public final class ReleaseWakePolicy {

    private ReleaseWakePolicy() {
    }

    public static boolean shouldRun(Instant now, Instant lastRunAt, long lastRunVersion, long currentVersion,
                                    Instant nextDueAt, Duration maxIdleSkip) {
        if (lastRunAt == null) {
            return true;
        }
        if (currentVersion != lastRunVersion) {
            return true;
        }
        if (nextDueAt != null && !now.isBefore(nextDueAt)) {
            return true;
        }
        return !now.isBefore(lastRunAt.plus(maxIdleSkip));
    }
}
