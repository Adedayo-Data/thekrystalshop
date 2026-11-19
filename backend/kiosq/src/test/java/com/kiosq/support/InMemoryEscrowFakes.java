package com.kiosq.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kiosq.audit.repository.AuditEntryRepository;
import com.kiosq.audit.service.AuditService;
import com.kiosq.ledger.entity.LedgerEntry;
import com.kiosq.ledger.entity.LedgerEntryType;
import com.kiosq.ledger.repository.LedgerEntryRepository;
import com.kiosq.ledger.service.LedgerService;
import com.kiosq.order.service.OrderStateMachine;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hand-written in-memory stand-ins for the ledger and audit repositories, wired into the real
 * {@link LedgerService}, {@link AuditService} and {@link OrderStateMachine}. No Spring and no database.
 */
public final class InMemoryEscrowFakes {

    /** One audit row as the repository received it. */
    public record AuditRow(UUID orderId, String action, String actorType, String actorId, UUID adminId,
                           String fromState, String toState, String details) {
    }

    public final List<LedgerEntry> ledgerRows = new ArrayList<>();
    public final List<AuditRow> auditRows = new ArrayList<>();
    public final MutableClock clock = new MutableClock();
    public final LedgerService ledgerService;
    public final AuditService auditService;
    public final OrderStateMachine stateMachine;

    private final AtomicLong ids = new AtomicLong();

    public InMemoryEscrowFakes() {
        LedgerEntryRepository ledgerRepo = proxy(LedgerEntryRepository.class, (p, m, a) -> switch (m.getName()) {
            case "insertIfAbsent" -> insertIfAbsent((UUID) a[0], (String) a[1], (long) a[2], (String) a[3]);
            case "findByIdempotencyKey" -> ledgerRows.stream()
                    .filter(e -> e.getIdempotencyKey().equals(a[0])).findFirst();
            case "findByOrderIdOrderByIdAsc" -> ledgerRows.stream()
                    .filter(e -> e.getOrderId().equals(a[0])).toList();
            case "sumByOrderId" -> ledgerRows.stream()
                    .filter(e -> e.getOrderId().equals(a[0])).mapToLong(LedgerEntry::getAmountKobo).sum();
            default -> throw new UnsupportedOperationException(m.getName());
        });
        AuditEntryRepository auditRepo = proxy(AuditEntryRepository.class, (p, m, a) -> {
            if (m.getName().equals("insert")) {
                auditRows.add(new AuditRow((UUID) a[0], (String) a[1], (String) a[2], (String) a[3], (UUID) a[4],
                        (String) a[5], (String) a[6], (String) a[7]));
                return 1;
            }
            throw new UnsupportedOperationException(m.getName());
        });
        this.ledgerService = new LedgerService(ledgerRepo, null);
        this.auditService = new AuditService(auditRepo, new ObjectMapper());
        this.stateMachine = new OrderStateMachine(ledgerService, auditService, clock);
    }

    public LedgerEntry firstRow(UUID orderId, LedgerEntryType type) {
        String key = orderId + ":" + type.name();
        return ledgerRows.stream().filter(e -> e.getIdempotencyKey().equals(key)).findFirst().orElse(null);
    }

    private int insertIfAbsent(UUID orderId, String type, long amount, String key) {
        if (ledgerRows.stream().anyMatch(e -> e.getIdempotencyKey().equals(key))) {
            return 0;
        }
        ledgerRows.add(newEntry(ids.incrementAndGet(), orderId, LedgerEntryType.valueOf(type), amount, key));
        return 1;
    }

    private static LedgerEntry newEntry(long id, UUID orderId, LedgerEntryType type, long amount, String key) {
        try {
            Constructor<LedgerEntry> c = LedgerEntry.class.getDeclaredConstructor();
            c.setAccessible(true);
            LedgerEntry e = c.newInstance();
            set(e, "id", id);
            set(e, "orderId", orderId);
            set(e, "entryType", type);
            set(e, "amountKobo", amount);
            set(e, "idempotencyKey", key);
            return e;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static void set(Object target, String field, Object value) throws ReflectiveOperationException {
        Field f = LedgerEntry.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(target, value);
    }

    @FunctionalInterface
    private interface Handler {
        Object handle(Object proxy, java.lang.reflect.Method method, Object[] args) throws Throwable;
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
            return handler.handle(p, m, a);
        };
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, h);
    }

    @SuppressWarnings("unused")
    private static <T> Optional<T> unused() {
        return Optional.empty();
    }
}
