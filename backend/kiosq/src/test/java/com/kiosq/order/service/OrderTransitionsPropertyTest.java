package com.kiosq.order.service;

import com.kiosq.order.entity.OrderState;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static com.kiosq.order.entity.OrderState.*;
import static org.assertj.core.api.Assertions.assertThat;

class OrderTransitionsPropertyTest {

    /** Independent copy of the allowed list from escrow-rules.md / requirements 3.1. */
    private static final Set<List<OrderState>> EXPECTED = Set.of(
            List.of(CREATED, PAID), List.of(CREATED, EXPIRED), List.of(CREATED, CANCELLED),
            List.of(PAID, DISPATCHED),
            List.of(DISPATCHED, DELIVERED),
            List.of(DELIVERED, RELEASABLE), List.of(DELIVERED, DISPUTED),
            List.of(DISPUTED, REFUNDED), List.of(DISPUTED, RELEASABLE),
            List.of(RELEASABLE, PAID_OUT));

    private static final Set<OrderState> TERMINAL = EnumSet.of(PAID_OUT, REFUNDED, CANCELLED, EXPIRED);

    @Provide
    Arbitrary<OrderState> states() {
        return Arbitraries.of(OrderState.class);
    }

    @Provide
    Arbitrary<List<OrderState>> requestSequences() {
        return Arbitraries.of(OrderState.class).list().ofMinSize(1).ofMaxSize(50);
    }

    // Feature: order-lifecycle-escrow, Property 1: Transition table is the only authority
    @Property(tries = 1000)
    void pairIsAllowedIffInTable(@ForAll("states") OrderState from, @ForAll("states") OrderState to) {
        assertThat(OrderTransitions.isAllowed(from, to)).isEqualTo(EXPECTED.contains(List.of(from, to)));
        if (TERMINAL.contains(from)) {
            assertThat(OrderTransitions.isAllowed(from, to)).isFalse();
            assertThat(OrderTransitions.isTerminal(from)).isTrue();
        }
    }

    // Feature: order-lifecycle-escrow, Property 1: Transition table is the only authority
    @Property(tries = 1000)
    void sequencesFromCreatedOnlyFollowAllowedEdges(@ForAll("requestSequences") List<OrderState> requests) {
        OrderState current = CREATED;
        for (OrderState requested : requests) {
            boolean allowed = OrderTransitions.isAllowed(current, requested);
            if (allowed) {
                assertThat(EXPECTED).contains(List.of(current, requested));
                assertThat(TERMINAL).doesNotContain(current);
                current = requested;
            } else {
                assertThat(EXPECTED).doesNotContain(List.of(current, requested));
            }
        }
        assertThat(OrderState.values()).contains(current);
    }
}
