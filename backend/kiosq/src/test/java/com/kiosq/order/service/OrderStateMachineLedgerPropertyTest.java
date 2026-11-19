package com.kiosq.order.service;

import com.kiosq.common.Actor;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.ledger.entity.LedgerEntry;
import com.kiosq.ledger.entity.LedgerEntryType;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import com.kiosq.support.InMemoryEscrowFakes;
import com.kiosq.support.InMemoryEscrowFakes.AuditRow;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** State machine and ledger properties, run against in-memory fakes (no Spring, no database). */
class OrderStateMachineLedgerPropertyTest {

    private static final Set<OrderState> HELD = EnumSet.of(OrderState.PAID, OrderState.DISPATCHED,
            OrderState.DELIVERED, OrderState.RELEASABLE, OrderState.DISPUTED);

    /** price, buyerFee, sellerFee with sellerFee <= price. */
    record Amounts(long price, long buyerFee, long sellerFee) {
        long total() {
            return price + buyerFee;
        }
    }

    @Provide
    Arbitrary<Amounts> amounts() {
        Arbitrary<Long> price = Arbitraries.oneOf(
                Arbitraries.longs().between(0, 5_000_000L),
                Arbitraries.longs().between(0, 1_000_000_000_000L));
        return price.flatMap(p -> Combinators.combine(
                Arbitraries.just(p),
                Arbitraries.longs().between(0, 1_000_000L),
                Arbitraries.oneOf(Arbitraries.just(0L), Arbitraries.just(p),
                        Arbitraries.longs().between(0, p))).as(Amounts::new));
    }

    @Provide
    Arbitrary<Actor> actors() {
        return Arbitraries.integers().between(0, 4).map(i -> switch (i) {
            case 0 -> Actor.buyer();
            case 1 -> Actor.seller(UUID.randomUUID());
            case 2 -> Actor.admin(UUID.randomUUID());
            case 3 -> Actor.system();
            default -> Actor.webhook();
        });
    }

    /** Seeds used to pick a path: each seed chooses one of the allowed targets at a step. */
    @Provide
    Arbitrary<List<Integer>> pathSeeds() {
        return Arbitraries.integers().between(0, 99).list().ofMinSize(0).ofMaxSize(8);
    }

    @Provide
    Arbitrary<List<OrderState>> requests() {
        return Arbitraries.of(OrderState.class).list().ofMinSize(1).ofMaxSize(50);
    }

    private static Order newOrder(Amounts a) {
        return new Order(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), a.price(), a.buyerFee(),
                a.sellerFee(), a.total(), "Ada", "08012345678", "1 Lagos Road", "h".repeat(64),
                Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:30:00Z"));
    }

    private static List<OrderState> validPath(List<Integer> seeds) {
        List<OrderState> path = new ArrayList<>();
        OrderState current = OrderState.CREATED;
        for (int seed : seeds) {
            List<OrderState> next = new ArrayList<>(OrderTransitions.allowedFrom(current));
            if (next.isEmpty()) {
                break;
            }
            next.sort(null);
            current = next.get(seed % next.size());
            path.add(current);
        }
        return path;
    }

    private static String snapshot(Order o) {
        return o.getState() + "|" + o.getPaidAt() + "|" + o.getDispatchedAt() + "|" + o.getDeliveredAt() + "|"
                + o.getInspectionDeadline() + "|" + o.getReleasableAt() + "|" + o.getPaidOutAt();
    }

    // Feature: order-lifecycle-escrow, Property 2: Transition bookkeeping
    @Property(tries = 1000)
    void transitionBookkeeping(@ForAll("amounts") Amounts amounts,
                               @ForAll("requests") List<OrderState> requests,
                               @ForAll("actors") Actor actor) {
        InMemoryEscrowFakes fakes = new InMemoryEscrowFakes();
        Order order = newOrder(amounts);
        for (OrderState target : requests) {
            OrderState before = order.getState();
            String orderBefore = snapshot(order);
            List<LedgerEntry> ledgerBefore = List.copyOf(fakes.ledgerRows);
            List<AuditRow> auditBefore = List.copyOf(fakes.auditRows);
            fakes.clock.advance(Duration.ofMinutes(1));
            Instant now = fakes.clock.instant();

            if (OrderTransitions.isAllowed(before, target)) {
                fakes.stateMachine.transition(order, target, actor, TransitionDetails.none());
                assertThat(order.getState()).isEqualTo(target);
                assertThat(fakes.auditRows).hasSize(auditBefore.size() + 1);
                AuditRow row = fakes.auditRows.get(fakes.auditRows.size() - 1);
                assertThat(row.orderId()).isEqualTo(order.getId());
                assertThat(row.fromState()).isEqualTo(before.name());
                assertThat(row.toState()).isEqualTo(target.name());
                assertThat(row.actorType()).isEqualTo(actor.type().name());
                if (actor.type() == Actor.Type.ADMIN) {
                    assertThat(row.adminId()).isEqualTo(actor.id());
                } else {
                    assertThat(row.adminId()).isNull();
                }
                // Timestamps come from the UTC clock.
                switch (target) {
                    case PAID -> assertThat(order.getPaidAt()).isEqualTo(now);
                    case DISPATCHED -> assertThat(order.getDispatchedAt()).isEqualTo(now);
                    case DELIVERED -> {
                        assertThat(order.getDeliveredAt()).isEqualTo(now);
                        assertThat(order.getInspectionDeadline()).isEqualTo(now.plus(Duration.ofHours(24)));
                    }
                    case RELEASABLE -> assertThat(order.getReleasableAt()).isEqualTo(now);
                    case PAID_OUT -> assertThat(order.getPaidOutAt()).isEqualTo(now);
                    default -> { }
                }
            } else {
                assertThatThrownBy(() ->
                        fakes.stateMachine.transition(order, target, actor, TransitionDetails.none()))
                        .isInstanceOfSatisfying(ApiException.class,
                                e -> assertThat(e.getCode()).isEqualTo(ErrorCode.INVALID_TRANSITION));
                assertThat(order.getState()).isEqualTo(before);
                assertThat(snapshot(order)).isEqualTo(orderBefore);
                assertThat(fakes.ledgerRows).isEqualTo(ledgerBefore);
                assertThat(fakes.auditRows).isEqualTo(auditBefore);
            }
        }
    }

    // Feature: order-lifecycle-escrow, Property 5: Ledger matches order state
    @Property(tries = 1000)
    void ledgerMatchesOrderState(@ForAll("amounts") Amounts a, @ForAll("pathSeeds") List<Integer> seeds) {
        InMemoryEscrowFakes fakes = new InMemoryEscrowFakes();
        Order order = newOrder(a);
        UUID id = order.getId();
        assertThat(fakes.ledgerService.heldBalance(id)).isZero();

        for (OrderState target : validPath(seeds)) {
            fakes.stateMachine.transition(order, target, Actor.system(), TransitionDetails.none());
            OrderState state = order.getState();
            List<LedgerEntry> rows = fakes.ledgerRows.stream().filter(e -> e.getOrderId().equals(id)).toList();
            long held = fakes.ledgerService.heldBalance(id);

            if (HELD.contains(state)) {
                assertThat(rows).hasSize(1);
                assertThat(rows.get(0).getEntryType()).isEqualTo(LedgerEntryType.PAYMENT_RECEIVED);
                assertThat(rows.get(0).getAmountKobo()).isEqualTo(a.total());
                assertThat(held).isEqualTo(a.total());
            } else if (state == OrderState.PAID_OUT) {
                long payout = a.price() - a.sellerFee();
                long fees = a.buyerFee() + a.sellerFee();
                assertThat(amountOf(rows, LedgerEntryType.PAYMENT_RECEIVED)).isEqualTo(a.total());
                if (payout > 0) {
                    assertThat(amountOf(rows, LedgerEntryType.PAYOUT)).isEqualTo(-payout);
                } else {
                    assertThat(amountOf(rows, LedgerEntryType.PAYOUT)).isNull();
                }
                if (fees > 0) {
                    assertThat(amountOf(rows, LedgerEntryType.FEE)).isEqualTo(-fees);
                } else {
                    assertThat(amountOf(rows, LedgerEntryType.FEE)).isNull();
                }
                assertThat(amountOf(rows, LedgerEntryType.REFUND)).isNull();
                assertThat(held).isZero();
                long received = a.total();
                assertThat(received).isEqualTo(held + payout + fees);
            } else if (state == OrderState.REFUNDED) {
                assertThat(rows).hasSize(2);
                assertThat(amountOf(rows, LedgerEntryType.PAYMENT_RECEIVED)).isEqualTo(a.total());
                assertThat(amountOf(rows, LedgerEntryType.REFUND)).isEqualTo(-a.total());
                assertThat(held).isZero();
            } else {
                // CREATED, CANCELLED, EXPIRED: never paid
                assertThat(rows).isEmpty();
                assertThat(held).isZero();
            }
        }
    }

    private static Long amountOf(List<LedgerEntry> rows, LedgerEntryType type) {
        return rows.stream().filter(e -> e.getEntryType() == type)
                .map(LedgerEntry::getAmountKobo).findFirst().orElse(null);
    }

    // Feature: order-lifecycle-escrow, Property 6: Ledger append is idempotent
    @Property(tries = 1000)
    void ledgerAppendIsIdempotent(@ForAll("amounts") Amounts a,
                                  @ForAll("ledgerTransitions") OrderState[] fromTo,
                                  @ForAll("repeats") int n) {
        InMemoryEscrowFakes fakes = new InMemoryEscrowFakes();
        Order order = newOrder(a);

        List<LedgerEntry> first = fakes.ledgerService.appendFor(order, fromTo[0], fromTo[1]);
        List<LedgerEntry> rowsAfterFirst = List.copyOf(fakes.ledgerRows);
        if (fromTo[1] != OrderState.PAID_OUT) {
            assertThat(first).isNotEmpty();
        }

        for (int i = 1; i < n; i++) {
            List<LedgerEntry> again = fakes.ledgerService.appendFor(order, fromTo[0], fromTo[1]);
            assertThat(again).containsExactlyElementsOf(first);
        }
        // No new rows, and every row is the very same object written the first time.
        assertThat(fakes.ledgerRows).containsExactlyElementsOf(rowsAfterFirst);
        long distinctKeys = fakes.ledgerRows.stream().map(LedgerEntry::getIdempotencyKey).distinct().count();
        assertThat(distinctKeys).isEqualTo(fakes.ledgerRows.size());
    }

    @Provide
    Arbitrary<OrderState[]> ledgerTransitions() {
        return Arbitraries.of(
                new OrderState[] {OrderState.CREATED, OrderState.PAID},
                new OrderState[] {OrderState.RELEASABLE, OrderState.PAID_OUT},
                new OrderState[] {OrderState.DISPUTED, OrderState.REFUNDED});
    }

    @Provide
    Arbitrary<Integer> repeats() {
        return Arbitraries.integers().between(1, 10);
    }
}
