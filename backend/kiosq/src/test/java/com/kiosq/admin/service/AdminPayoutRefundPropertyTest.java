package com.kiosq.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.kiosq.admin.dto.DisputeView;
import com.kiosq.admin.dto.MarkPaidResponse;
import com.kiosq.admin.dto.PayoutQueueItem;
import com.kiosq.auth.AdminPrincipal;
import com.kiosq.common.Actor;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.dispute.entity.Dispute;
import com.kiosq.dispute.entity.DisputeReason;
import com.kiosq.dispute.entity.DisputeStatus;
import com.kiosq.dispute.repository.DisputeRepository;
import com.kiosq.ledger.entity.LedgerEntryType;
import com.kiosq.order.dto.PayoutQueueRow;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import com.kiosq.order.repository.OrderRepository;
import com.kiosq.order.service.TransitionDetails;
import com.kiosq.seller.entity.Seller;
import com.kiosq.support.InMemoryEscrowFakes;
import jakarta.persistence.EntityManager;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Properties 21 and 22, run against the real services with in-memory repositories. */
class AdminPayoutRefundPropertyTest {

    private static final Instant BASE = Instant.parse("2026-01-01T00:00:00Z");
    private static final Actor SYSTEM = Actor.admin(UUID.randomUUID());
    private static final AdminPrincipal ADMIN = new AdminPrincipal(UUID.randomUUID());

    /** Everything one test run needs. */
    private static final class World {
        final InMemoryEscrowFakes fakes = new InMemoryEscrowFakes();
        final Map<UUID, Order> orders = new LinkedHashMap<>();
        final Map<UUID, Seller> sellers = new LinkedHashMap<>();
        final Map<UUID, Dispute> disputes = new LinkedHashMap<>();
        final PayoutService payouts;
        final DisputeAdminService disputeService;

        World() {
            OrderRepository orderRepo = proxy(OrderRepository.class, (m, a) -> switch (m) {
                case "findByIdForUpdate", "findById" -> Optional.ofNullable(orders.get((UUID) a[0]));
                case "findPayoutQueue" -> orders.values().stream()
                        .filter(o -> o.getState() == OrderState.RELEASABLE)
                        .sorted(Comparator.comparing(Order::getReleasableAt).thenComparing(Order::getId))
                        .map(o -> new PayoutQueueRow(o, sellers.get(o.getSellerId())))
                        .toList();
                default -> throw new UnsupportedOperationException(m);
            });
            DisputeRepository disputeRepo = proxy(DisputeRepository.class, (m, a) -> switch (m) {
                case "findById" -> Optional.ofNullable(disputes.get((UUID) a[0]));
                case "saveAndFlush" -> a[0];
                default -> throw new UnsupportedOperationException(m);
            });
            EntityManager em = proxy(EntityManager.class, (m, a) -> {
                if (m.equals("refresh")) {
                    return null;
                }
                throw new UnsupportedOperationException(m);
            });
            payouts = new PayoutService(orderRepo, fakes.stateMachine);
            disputeService = new DisputeAdminService(disputeRepo, orderRepo, fakes.stateMachine, em, fakes.clock);
        }

        Order newOrder(OrderState target, long price, long sellerFee, Instant releasableAt) {
            Seller seller = new Seller(UUID.randomUUID(), "s" + sellers.size() + "@x.com", "h", "Seller");
            seller.setBankDetails("Bank" + sellers.size(), "000000" + sellers.size(), "Name" + sellers.size());
            sellers.put(seller.getId(), seller);
            Order o = new Order(UUID.randomUUID(), UUID.randomUUID(), seller.getId(), price, 0L, sellerFee,
                    price, "Buyer", "08000000000", "Addr", "hash", BASE, BASE.plus(Duration.ofMinutes(30)));
            orders.put(o.getId(), o);
            fakes.clock.set(BASE);
            walk(o, target, releasableAt);
            return o;
        }

        private void walk(Order o, OrderState target, Instant releasableAt) {
            List<OrderState> path = switch (target) {
                case CREATED -> List.of();
                case PAID -> List.of(OrderState.PAID);
                case DISPATCHED -> List.of(OrderState.PAID, OrderState.DISPATCHED);
                case DELIVERED -> List.of(OrderState.PAID, OrderState.DISPATCHED, OrderState.DELIVERED);
                case RELEASABLE -> List.of(OrderState.PAID, OrderState.DISPATCHED, OrderState.DELIVERED,
                        OrderState.RELEASABLE);
                case DISPUTED -> List.of(OrderState.PAID, OrderState.DISPATCHED, OrderState.DELIVERED,
                        OrderState.DISPUTED);
                case PAID_OUT -> List.of(OrderState.PAID, OrderState.DISPATCHED, OrderState.DELIVERED,
                        OrderState.RELEASABLE, OrderState.PAID_OUT);
                case REFUNDED -> List.of(OrderState.PAID, OrderState.DISPATCHED, OrderState.DELIVERED,
                        OrderState.DISPUTED, OrderState.REFUNDED);
                case EXPIRED -> List.of(OrderState.EXPIRED);
                case CANCELLED -> List.of(OrderState.CANCELLED);
            };
            for (OrderState s : path) {
                if (s == OrderState.RELEASABLE) {
                    fakes.clock.set(releasableAt);
                }
                fakes.stateMachine.transition(o, s, SYSTEM, TransitionDetails.of(Map.of()));
            }
            fakes.clock.set(releasableAt.plusSeconds(60));
        }

        Dispute newDispute(Order disputed) {
            Dispute d = new Dispute(UUID.randomUUID(), disputed.getId(), DisputeReason.DAMAGED, "note",
                    new String[] {"u"}, BASE);
            disputes.put(d.getId(), d);
            return d;
        }

        long ledgerCount(LedgerEntryType type) {
            return fakes.ledgerRows.stream().filter(e -> e.getEntryType() == type).count();
        }

        long auditCountTo(UUID orderId, OrderState to) {
            return fakes.auditRows.stream()
                    .filter(r -> r.orderId().equals(orderId) && to.name().equals(r.toState())).count();
        }
    }

    @FunctionalInterface
    private interface Handler {
        Object handle(String method, Object[] args) throws Throwable;
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Handler handler) {
        InvocationHandler h = (p, m, a) -> {
            if (m.getDeclaringClass() == Object.class) {
                return switch (m.getName()) {
                    case "hashCode" -> System.identityHashCode(p);
                    case "equals" -> p == a[0];
                    default -> type.getSimpleName() + "Fake";
                };
            }
            return handler.handle(m.getName(), a);
        };
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, h);
    }

    // ---------- generators ----------

    private record OrderSpec(OrderState state, long price, long fee, long releasableOffsetSeconds) {
    }

    @Provide
    Arbitrary<List<OrderSpec>> orderSpecs() {
        Arbitrary<OrderSpec> spec = Combinators.combine(
                Arbitraries.of(OrderState.values()),
                Arbitraries.longs().between(100L, 5_000_000L),
                Arbitraries.longs().between(0L, 99L),
                Arbitraries.longs().between(0L, 1_000_000L))
                .as(OrderSpec::new);
        return spec.list().ofMinSize(0).ofMaxSize(15);
    }

    @Provide
    Arbitrary<String> coreReferences() {
        return Arbitraries.strings().alpha().numeric().ofMinLength(1).ofMaxLength(100);
    }

    @Provide
    Arbitrary<String> padding() {
        return Arbitraries.strings().withChars(' ', '\t').ofMaxLength(3);
    }

    @Provide
    Arbitrary<String> badReferences() {
        Arbitrary<String> blank = Arbitraries.strings().withChars(' ', '\t', '\n').ofMaxLength(10);
        Arbitrary<String> tooLong = Arbitraries.strings().alpha().ofMinLength(101).ofMaxLength(140)
                .map(s -> " " + s + " ");
        return Arbitraries.oneOf(blank, tooLong, Arbitraries.just(null));
    }

    // ---------- Property 21 ----------

    // Feature: order-lifecycle-escrow, Property 21: Payout queue content and order
    /** Validates: Requirements 12.1, 12.10 */
    @Property(tries = 300)
    void payoutQueueHoldsExactlyReleasableOrdersOldestFirst(@ForAll("orderSpecs") List<OrderSpec> specs) {
        World w = new World();
        List<Order> releasable = new ArrayList<>();
        for (OrderSpec s : specs) {
            long fee = Math.min(s.fee(), s.price());
            Order o = w.newOrder(s.state(), s.price(), fee, BASE.plusSeconds(s.releasableOffsetSeconds()));
            if (s.state() == OrderState.RELEASABLE) {
                releasable.add(o);
            }
        }

        List<PayoutQueueItem> queue = w.payouts.queue();

        assertThat(queue).extracting(PayoutQueueItem::orderId)
                .containsExactlyInAnyOrderElementsOf(releasable.stream().map(Order::getId).toList());
        assertThat(queue).extracting(PayoutQueueItem::releasableAt).isSorted();
        Map<UUID, Order> byId = new LinkedHashMap<>();
        releasable.forEach(o -> byId.put(o.getId(), o));
        for (PayoutQueueItem item : queue) {
            Order o = byId.get(item.orderId());
            assertThat(item.payoutKobo()).isEqualTo(o.getItemPriceKobo() - o.getSellerFeeKobo());
            assertThat(item.sellerFeeKobo()).isEqualTo(o.getSellerFeeKobo());
            Seller s = w.sellers.get(o.getSellerId());
            assertThat(item.bankName()).isEqualTo(s.getBankName());
            assertThat(item.accountNumber()).isEqualTo(s.getAccountNumber());
            assertThat(item.accountName()).isEqualTo(s.getAccountName());
        }
    }

    // ---------- Property 22 ----------

    // Feature: order-lifecycle-escrow, Property 22: Admin actions are idempotent and conflict-safe
    /** Validates: Requirements 12.4, 12.5, 12.6 */
    @Property(tries = 300)
    void repeatedMarkPaidWritesOnePayoutAndReturnsSameResult(
            @ForAll("coreReferences") String core, @ForAll("padding") String pad,
            @ForAll("coreReferences") String other, @ForAll int repeats) {
        int n = 1 + Math.floorMod(repeats, 5);
        World w = new World();
        Order o = w.newOrder(OrderState.RELEASABLE, 1_000_000L, 5_000L, BASE);

        MarkPaidResponse first = w.payouts.markPaid(ADMIN, o.getId(), pad + core + pad);
        for (int i = 0; i < n; i++) {
            assertThat(w.payouts.markPaid(ADMIN, o.getId(), core)).isEqualTo(first);
        }

        assertThat(first.transferReference()).isEqualTo(core);
        assertThat(w.ledgerCount(LedgerEntryType.PAYOUT)).isEqualTo(1);
        assertThat(w.auditCountTo(o.getId(), OrderState.PAID_OUT)).isEqualTo(1);

        if (!other.equals(core)) {
            int ledgerBefore = w.fakes.ledgerRows.size();
            int auditBefore = w.fakes.auditRows.size();
            assertThatThrownBy(() -> w.payouts.markPaid(ADMIN, o.getId(), other))
                    .isInstanceOfSatisfying(ApiException.class,
                            e -> assertThat(e.getCode()).isEqualTo(ErrorCode.TRANSFER_REFERENCE_CONFLICT));
            assertThat(o.getPayoutReference()).isEqualTo(core);
            assertThat(w.fakes.ledgerRows).hasSize(ledgerBefore);
            assertThat(w.fakes.auditRows).hasSize(auditBefore);
        }
    }

    // Feature: order-lifecycle-escrow, Property 22: Admin actions are idempotent and conflict-safe
    /** Validates: Requirements 12.4, 12.5, 12.6 */
    @Property(tries = 300)
    void invalidMarkPaidReferenceIsRejectedAndChangesNothing(@ForAll("badReferences") String bad) {
        World w = new World();
        Order o = w.newOrder(OrderState.RELEASABLE, 1_000_000L, 0L, BASE);
        int ledgerBefore = w.fakes.ledgerRows.size();
        int auditBefore = w.fakes.auditRows.size();

        assertThatThrownBy(() -> w.payouts.markPaid(ADMIN, o.getId(), bad))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));

        assertThat(o.getState()).isEqualTo(OrderState.RELEASABLE);
        assertThat(o.getPayoutReference()).isNull();
        assertThat(w.fakes.ledgerRows).hasSize(ledgerBefore);
        assertThat(w.fakes.auditRows).hasSize(auditBefore);
    }

    // Feature: order-lifecycle-escrow, Property 22: Admin actions are idempotent and conflict-safe
    /** Validates: Requirements 13.9, 13.10 */
    @Property(tries = 300)
    void repeatedRefundResolutionWritesOneRefundAndConflictsOnDifferentReference(
            @ForAll("coreReferences") String core, @ForAll("padding") String pad,
            @ForAll("coreReferences") String other, @ForAll int repeats) {
        int n = 1 + Math.floorMod(repeats, 5);
        World w = new World();
        Order o = w.newOrder(OrderState.DISPUTED, 1_000_000L, 0L, BASE);
        Dispute d = w.newDispute(o);

        DisputeView first = w.disputeService.resolve(ADMIN, d.getId(), "REFUND", pad + core + pad);
        for (int i = 0; i < n; i++) {
            assertThat(w.disputeService.resolve(ADMIN, d.getId(), "REFUND", core)).isEqualTo(first);
        }

        assertThat(first.status()).isEqualTo(DisputeStatus.RESOLVED_REFUND.name());
        assertThat(first.refundTransferReference()).isEqualTo(core);
        assertThat(o.getState()).isEqualTo(OrderState.REFUNDED);
        assertThat(w.ledgerCount(LedgerEntryType.REFUND)).isEqualTo(1);
        assertThat(w.auditCountTo(o.getId(), OrderState.REFUNDED)).isEqualTo(1);

        int ledgerBefore = w.fakes.ledgerRows.size();
        int auditBefore = w.fakes.auditRows.size();
        if (!other.equals(core)) {
            assertThatThrownBy(() -> w.disputeService.resolve(ADMIN, d.getId(), "REFUND", other))
                    .isInstanceOfSatisfying(ApiException.class,
                            e -> assertThat(e.getCode()).isEqualTo(ErrorCode.DISPUTE_ALREADY_RESOLVED));
        }
        assertThatThrownBy(() -> w.disputeService.resolve(ADMIN, d.getId(), "RELEASE", null))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.DISPUTE_ALREADY_RESOLVED));
        assertThat(d.getRefundTransferReference()).isEqualTo(core);
        assertThat(w.fakes.ledgerRows).hasSize(ledgerBefore);
        assertThat(w.fakes.auditRows).hasSize(auditBefore);
    }

    // Feature: order-lifecycle-escrow, Property 22: Admin actions are idempotent and conflict-safe
    /** Validates: Requirements 13.9, 13.10 */
    @Property(tries = 300)
    void invalidRefundReferenceIsRejectedAndChangesNothing(@ForAll("badReferences") String bad) {
        World w = new World();
        Order o = w.newOrder(OrderState.DISPUTED, 1_000_000L, 0L, BASE);
        Dispute d = w.newDispute(o);
        int ledgerBefore = w.fakes.ledgerRows.size();
        int auditBefore = w.fakes.auditRows.size();

        assertThatThrownBy(() -> w.disputeService.resolve(ADMIN, d.getId(), "REFUND", bad))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));

        assertThat(d.getStatus()).isEqualTo(DisputeStatus.OPEN);
        assertThat(o.getState()).isEqualTo(OrderState.DISPUTED);
        assertThat(w.fakes.ledgerRows).hasSize(ledgerBefore);
        assertThat(w.fakes.auditRows).hasSize(auditBefore);
    }
}
