package com.kiosq.support;

import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import com.kiosq.order.repository.OrderRepository;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** In-memory {@link OrderRepository} covering the methods the release job uses. No Spring, no database. */
public final class InMemoryOrderRepository {
    public final Map<UUID, Order> store = new LinkedHashMap<>();
    public final OrderRepository repository;

    public InMemoryOrderRepository() {
        this.repository = (OrderRepository) Proxy.newProxyInstance(OrderRepository.class.getClassLoader(),
                new Class<?>[] {OrderRepository.class}, (p, m, a) -> {
                    if (m.getDeclaringClass() == Object.class) {
                        return switch (m.getName()) {
                            case "hashCode" -> System.identityHashCode(p);
                            case "equals" -> p == a[0];
                            default -> "InMemoryOrderRepository";
                        };
                    }
                    return switch (m.getName()) {
                        case "findByIdForUpdate", "findById" -> Optional.ofNullable(store.get((UUID) a[0]));
                        case "save", "saveAndFlush" -> {
                            Order o = (Order) a[0];
                            store.put(o.getId(), o);
                            yield o;
                        }
                        case "findByPaymentReference" -> store.values().stream()
                                .filter(o -> a[0] != null && a[0].equals(o.getPaymentReference())).findFirst();
                        case "findOverdueDeliveredIds" -> store.values().stream()
                                .filter(o -> o.getState() == OrderState.DELIVERED
                                        && !o.getInspectionDeadline().isAfter((Instant) a[0]))
                                .sorted(java.util.Comparator.comparing(Order::getInspectionDeadline))
                                .map(Order::getId).toList();
                        case "findExpiredCreatedIds" -> store.values().stream()
                                .filter(o -> o.getState() == OrderState.CREATED
                                        && !o.getExpiresAt().isAfter((Instant) a[0]))
                                .sorted(java.util.Comparator.comparing(Order::getExpiresAt))
                                .map(Order::getId).toList();
                        default -> throw new UnsupportedOperationException(m.getName());
                    };
                });
    }

    public void add(Order order) {
        store.put(order.getId(), order);
    }
}
