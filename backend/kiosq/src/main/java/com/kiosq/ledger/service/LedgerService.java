package com.kiosq.ledger.service;

import com.kiosq.ledger.entity.LedgerEntry;
import com.kiosq.ledger.entity.LedgerEntryType;
import com.kiosq.ledger.repository.LedgerEntryRepository;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Appends money movements. Entries are never updated or deleted. The idempotency key is {@code orderId:type},
 * so repeating a call returns the original row and writes nothing.
 */
@Service
public class LedgerService {

    /** One order whose ledger balance does not match its state. */
    public record Discrepancy(UUID orderId, OrderState state, long expectedKobo, long actualKobo) {
    }

    private final LedgerEntryRepository repository;
    private final EntityManager entityManager;

    public LedgerService(LedgerEntryRepository repository, EntityManager entityManager) {
        this.repository = repository;
        this.entityManager = entityManager;
    }

    /** Writes the entries owed for the transition from to to. Returns the rows (new or original), possibly empty. */
    @Transactional
    public List<LedgerEntry> appendFor(Order order, OrderState from, OrderState to) {
        List<LedgerEntry> written = new ArrayList<>();
        if (from == OrderState.CREATED && to == OrderState.PAID) {
            written.add(append(order, LedgerEntryType.PAYMENT_RECEIVED, order.getTotalKobo()));
        }
        if (to == OrderState.PAID_OUT) {
            long payout = Math.subtractExact(order.getItemPriceKobo(), order.getSellerFeeKobo());
            if (payout > 0) {
                written.add(append(order, LedgerEntryType.PAYOUT, -payout));
            }
            long fees = Math.addExact(order.getBuyerFeeKobo(), order.getSellerFeeKobo());
            if (fees > 0) {
                written.add(append(order, LedgerEntryType.FEE, -fees));
            }
        }
        if (to == OrderState.REFUNDED) {
            written.add(append(order, LedgerEntryType.REFUND, -order.getTotalKobo()));
        }
        return written;
    }

    private LedgerEntry append(Order order, LedgerEntryType type, long signedKobo) {
        String key = order.getId() + ":" + type.name();
        repository.insertIfAbsent(order.getId(), type.name(), signedKobo, key);
        return repository.findByIdempotencyKey(key).orElseThrow(
                () -> new IllegalStateException("Ledger entry missing after insert"));
    }

    /** Sum of all entries for the order: the money Kiosq currently holds for it. */
    @Transactional(readOnly = true)
    public long heldBalance(UUID orderId) {
        return repository.sumByOrderId(orderId);
    }

    /**
     * Checks every order: the held balance must equal the total for PAID, DISPATCHED, DELIVERED, RELEASABLE and
     * DISPUTED, and be zero for every other state (PAID_OUT, REFUNDED, CREATED, CANCELLED, EXPIRED).
     * An empty list means the ledger reconciles.
     */
    @Transactional(readOnly = true)
    public List<Discrepancy> reconcile() {
        List<Object[]> rows = entityManager.createQuery(
                "select o.id, o.state, o.totalKobo, coalesce(sum(e.amountKobo), 0) "
                        + "from Order o left join LedgerEntry e on e.orderId = o.id "
                        + "group by o.id, o.state, o.totalKobo", Object[].class).getResultList();
        List<Discrepancy> bad = new ArrayList<>();
        for (Object[] r : rows) {
            OrderState state = (OrderState) r[1];
            long total = (Long) r[2];
            long actual = ((Number) r[3]).longValue();
            long expected = isHeld(state) ? total : 0L;
            if (expected != actual) {
                bad.add(new Discrepancy((UUID) r[0], state, expected, actual));
            }
        }
        return bad;
    }

    private static boolean isHeld(OrderState s) {
        return switch (s) {
            case PAID, DISPATCHED, DELIVERED, RELEASABLE, DISPUTED -> true;
            default -> false;
        };
    }
}
