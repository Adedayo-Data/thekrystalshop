package com.kiosq.notify;

import com.kiosq.order.entity.Order;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.stereotype.Component;

/**
 * Notifier that records requests in memory and makes no network call. It is the only notifier in the beta,
 * and tests can autowire it to read calls or to make chosen orders fail.
 */
@Component
public class StubNotifier implements Notifier {

    private final List<UUID> requests = new CopyOnWriteArrayList<>();
    private final Set<UUID> failing = ConcurrentHashMap.newKeySet();

    @Override
    public void requestConfirmation(Order order) {
        requests.add(order.getId());
        if (failing.contains(order.getId())) {
            throw new IllegalStateException("Stub notifier configured to fail");
        }
    }

    /** Every attempt, successful or failed, in call order. */
    public List<UUID> requests() {
        return List.copyOf(requests);
    }

    public long requestCount(UUID orderId) {
        return requests.stream().filter(orderId::equals).count();
    }

    public void failFor(UUID orderId) {
        failing.add(orderId);
    }

    public void stopFailingFor(UUID orderId) {
        failing.remove(orderId);
    }

    public void reset() {
        requests.clear();
        failing.clear();
    }
}
