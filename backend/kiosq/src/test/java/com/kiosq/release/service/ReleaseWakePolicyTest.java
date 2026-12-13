package com.kiosq.release.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** When a 5-minute release check may skip the database, and when it must run a full pass. No Docker needed. */
class ReleaseWakePolicyTest {

    private static final Instant LAST = Instant.parse("2026-12-11T10:00:00Z");
    private static final Duration SKIP = Duration.ofHours(6);

    @Test
    void runsWhenThereHasBeenNoPassYet() {
        assertThat(ReleaseWakePolicy.shouldRun(LAST, null, 0, 0, null, SKIP)).isTrue();
    }

    @Test
    void skipsWhenNothingChangedAndNothingIsDue() {
        Instant now = LAST.plus(Duration.ofMinutes(5));
        assertThat(ReleaseWakePolicy.shouldRun(now, LAST, 3, 3, null, SKIP)).isFalse();
        assertThat(ReleaseWakePolicy.shouldRun(now, LAST, 3, 3, now.plusSeconds(1), SKIP)).isFalse();
    }

    @Test
    void runsWhenAnOrderChanged() {
        Instant now = LAST.plus(Duration.ofMinutes(5));
        assertThat(ReleaseWakePolicy.shouldRun(now, LAST, 3, 4, null, SKIP)).isTrue();
    }

    @Test
    void runsWhenSomethingIsDueOrOverdue() {
        Instant now = LAST.plus(Duration.ofMinutes(35));
        // An unpaid order expiring or an inspection window ending exactly now, or earlier.
        assertThat(ReleaseWakePolicy.shouldRun(now, LAST, 3, 3, now, SKIP)).isTrue();
        assertThat(ReleaseWakePolicy.shouldRun(now, LAST, 3, 3, now.minusSeconds(60), SKIP)).isTrue();
    }

    @Test
    void runsAtLeastOncePerSafetyInterval() {
        assertThat(ReleaseWakePolicy.shouldRun(LAST.plus(SKIP).minusSeconds(1), LAST, 3, 3, null, SKIP)).isFalse();
        assertThat(ReleaseWakePolicy.shouldRun(LAST.plus(SKIP), LAST, 3, 3, null, SKIP)).isTrue();
    }
}
