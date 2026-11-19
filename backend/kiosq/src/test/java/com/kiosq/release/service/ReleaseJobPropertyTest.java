package com.kiosq.release.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.kiosq.notify.StubNotifier;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import com.kiosq.support.InMemoryEscrowFakes;
import com.kiosq.support.InMemoryOrderRepository;
import java.lang.reflect.Field;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

class ReleaseJobPropertyTest {

    private static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");

    /** Generated order: state, seconds from NOW for the relevant deadline, confirmation counter and last request. */
    record Spec(OrderState state, long offsetSeconds, int count, Long lastAgoSeconds) {
    }

    record Snapshot(UUID id, OrderState state, int count, Instant last, Instant releasableAt) {
    }

    record Fixture(InMemoryEscrowFakes fakes, InMemoryOrderRepository repo, StubNotifier notifier, ReleaseJob job,
                   List<Order> orders) {
    }

    @Provide
    Arbitrary<List<Spec>> mixedSpecs() {
        Arbitrary<Spec> spec = Combinators.combine(
                Arbitraries.of(OrderState.CREATED, OrderState.PAID, OrderState.DISPATCHED, OrderState.DELIVERED,
                        OrderState.DISPUTED, OrderState.RELEASABLE, OrderState.PAID_OUT),
                Arbitraries.longs().between(-200_000L, 100_000L),
                Arbitraries.integers().between(0, 4),
                Arbitraries.oneOf(Arbitraries.just((Long) null), Arbitraries.longs().between(0L, 100_000L)))
                .as(Spec::new);
        return spec.list().ofMaxSize(15);
    }

    @Provide
    Arbitrary<List<Long>> createdAges() {
        // Age in seconds of each CREATED order; the exact 30-minute boundary is left out on purpose.
        return Arbitraries.longs().between(0L, 7_200L).filter(s -> s != 1_800L).list().ofMaxSize(15);
    }

    // Feature: order-lifecycle-escrow, Property 19: Release job is idempotent
    // **Validates: Requirements 11.6, 16.10**
    @Property(tries = 500)
    void releaseJobIsIdempotent(@ForAll("mixedSpecs") List<Spec> specs) throws Exception {
        Fixture f = fixture();
        for (Spec s : specs) {
            Order o = newOrder(s.state() == OrderState.CREATED ? NOW.plusSeconds(s.offsetSeconds()) : NOW.minusSeconds(1));
            if (s.state() != OrderState.CREATED) {
                setField(o, "state", s.state());
                o.setInspectionDeadline(NOW.plusSeconds(s.offsetSeconds()));
                o.setConfirmRequestCount(s.count());
                o.setLastConfirmRequestAt(s.lastAgoSeconds() == null ? null : NOW.minusSeconds(s.lastAgoSeconds()));
            }
            f.repo().add(o);
            f.orders().add(o);
        }

        f.job().runOnce();
        List<Snapshot> afterFirst = snapshot(f);
        int ledgerFirst = f.fakes().ledgerRows.size();
        int auditFirst = f.fakes().auditRows.size();
        int notifiedFirst = f.notifier().requests().size();

        f.job().runOnce();

        assertThat(snapshot(f)).isEqualTo(afterFirst);
        assertThat(f.fakes().ledgerRows).hasSize(ledgerFirst);
        assertThat(f.fakes().auditRows).hasSize(auditFirst);
        assertThat(f.notifier().requests()).hasSize(notifiedFirst);
    }

    // Feature: order-lifecycle-escrow, Property 20: Unpaid orders expire
    // **Validates: Requirements 11.7**
    @Property(tries = 200)
    void unpaidOrdersExpire(@ForAll("createdAges") List<Long> agesSeconds) {
        Fixture f = fixture();
        for (long age : agesSeconds) {
            Instant created = NOW.minusSeconds(age);
            Order o = newOrder(created);
            f.repo().add(o);
            f.orders().add(o);
        }

        f.job().runOnce();

        for (int i = 0; i < agesSeconds.size(); i++) {
            Order o = f.orders().get(i);
            boolean shouldExpire = agesSeconds.get(i) > Duration.ofMinutes(30).toSeconds();
            assertThat(o.getState()).isEqualTo(shouldExpire ? OrderState.EXPIRED : OrderState.CREATED);
        }
        long expired = agesSeconds.stream().filter(a -> a > 1_800L).count();
        assertThat(f.fakes().ledgerRows).isEmpty();
        assertThat(f.fakes().auditRows).hasSize((int) expired);
        assertThat(f.fakes().auditRows).allSatisfy(r -> {
            assertThat(r.actorType()).isEqualTo("SYSTEM");
            assertThat(r.toState()).isEqualTo("EXPIRED");
        });
        assertThat(f.notifier().requests()).isEmpty();
    }

    private static Fixture fixture() {
        InMemoryEscrowFakes fakes = new InMemoryEscrowFakes();
        fakes.clock.set(NOW);
        InMemoryOrderRepository repo = new InMemoryOrderRepository();
        StubNotifier notifier = new StubNotifier();
        ReleaseJob job = new ReleaseJob(repo.repository, fakes.stateMachine, fakes.auditService, notifier,
                new ReleaseProperties(), fakes.clock, new NoopTransactionManager());
        return new Fixture(fakes, repo, notifier, job, new ArrayList<>());
    }

    private static Order newOrder(Instant created) {
        return new Order(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1000, 0, 0, 1000,
                "Buyer", "08000000000", "Lagos", "hash", created, created.plus(Duration.ofMinutes(30)));
    }

    private static List<Snapshot> snapshot(Fixture f) {
        return f.orders().stream().map(o -> new Snapshot(o.getId(), o.getState(), o.getConfirmRequestCount(),
                o.getLastConfirmRequestAt(), o.getReleasableAt())).toList();
    }

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = Order.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static final class NoopTransactionManager implements PlatformTransactionManager {
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
        }

        @Override
        public void rollback(TransactionStatus status) {
        }
    }
}
