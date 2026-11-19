package com.kiosq.release.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.kiosq.order.entity.OrderState;
import com.kiosq.release.service.ReleasePolicy.Action;
import java.time.Duration;
import java.time.Instant;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class ReleasePolicyPropertyTest {

    private static final Instant BASE = Instant.parse("2026-01-01T00:00:00Z");

    @Provide
    Arbitrary<Instant> instants() {
        return Arbitraries.longs().between(-100_000L, 100_000L).map(BASE::plusSeconds);
    }

    @Provide
    Arbitrary<ReleaseConfig> configs() {
        return Combinators.combine(
                Arbitraries.integers().between(0, 5),
                Arbitraries.longs().between(0L, 50_000L))
                .as((max, secs) -> new ReleaseConfig(max, Duration.ofSeconds(secs)));
    }

    @Provide
    Arbitrary<ReleaseCandidate> candidates() {
        Arbitrary<Instant> lastOrNull = Arbitraries.oneOf(Arbitraries.just((Instant) null), instants());
        return Combinators.combine(
                Arbitraries.of(OrderState.class),
                instants(),
                Arbitraries.integers().between(0, 6),
                lastOrNull)
                .as(ReleaseCandidate::new);
    }

    // Feature: order-lifecycle-escrow, Property 18: Release decision
    // **Validates: Requirements 10.10, 11.2, 11.3, 11.4**
    @Property(tries = 1000)
    void releaseDecisionMatchesRules(
            @ForAll("candidates") ReleaseCandidate o,
            @ForAll("instants") Instant now,
            @ForAll("configs") ReleaseConfig cfg) {
        Action actual = ReleasePolicy.decide(o, now, cfg);

        boolean overdue = o.state() == OrderState.DELIVERED && o.inspectionDeadline().isBefore(now);
        boolean intervalPassed = o.lastConfirmRequestAt() == null
                || !o.lastConfirmRequestAt().plus(cfg.interval()).isAfter(now);

        Action expected;
        if (!overdue || !intervalPassed) {
            expected = Action.NONE;
        } else if (o.confirmRequestCount() >= cfg.maxRequests()) {
            expected = Action.RELEASE;
        } else {
            expected = Action.REQUEST_CONFIRMATION;
        }
        assertThat(actual).isEqualTo(expected);

        if (o.state() != OrderState.DELIVERED) {
            assertThat(actual).isEqualTo(Action.NONE);
        }
        if (!o.inspectionDeadline().isBefore(now)) {
            assertThat(actual).isEqualTo(Action.NONE);
        }
    }

    // Feature: order-lifecycle-escrow, Property 17: Inspection window boundary
    // **Validates: Requirements 10.5, 11.5**
    @Property(tries = 1000)
    void windowBoundary(@ForAll("instants") Instant deadline, @ForAll("instants") Instant now) {
        boolean open = InspectionWindow.isOpen(now, deadline);
        assertThat(open).isEqualTo(!now.isAfter(deadline));
        assertThat(InspectionWindow.isClosed(now, deadline)).isEqualTo(now.isAfter(deadline));
        // exactly one of open / closed holds
        assertThat(open).isNotEqualTo(InspectionWindow.isClosed(now, deadline));

        // never both reportable and releasable at once
        ReleaseCandidate c = new ReleaseCandidate(OrderState.DELIVERED, deadline, 99, null);
        Action action = ReleasePolicy.decide(c, now, new ReleaseConfig(0, Duration.ZERO));
        if (open) {
            assertThat(action).isEqualTo(Action.NONE);
        } else {
            assertThat(action).isEqualTo(Action.RELEASE);
        }
    }

    // Feature: order-lifecycle-escrow, Property 17: Inspection window boundary (exact boundary)
    // **Validates: Requirements 10.5, 11.5**
    @Property(tries = 200)
    void exactDeadlineIsStillOpen(@ForAll("instants") Instant deadline) {
        assertThat(InspectionWindow.isOpen(deadline, deadline)).isTrue();
        assertThat(InspectionWindow.isOpen(deadline.plusNanos(1), deadline)).isFalse();
        assertThat(InspectionWindow.isOpen(deadline.minusNanos(1), deadline)).isTrue();
    }
}
