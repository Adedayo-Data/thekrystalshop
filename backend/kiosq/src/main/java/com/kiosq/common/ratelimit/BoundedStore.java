package com.kiosq.common.ratelimit;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * A map with a strict size cap. Lookups of existing keys take no store-wide lock. Creating a key takes one lock,
 * and at the cap it first evicts evictable entries, oldest last access first. Eviction retires an entry under its
 * own lock and only then removes it from the map.
 */
public class BoundedStore<V extends Expirable> {

    public static final int DEFAULT_MAX_ENTRIES = 10_000;
    public static final Duration DEFAULT_IDLE_EVICTION = Duration.ofHours(1);

    private final ConcurrentHashMap<String, V> map = new ConcurrentHashMap<>();
    private final int maxEntries;
    private final long idleNanos;
    private final LongSupplier nanoClock;
    private final Object createLock = new Object();

    public BoundedStore(int maxEntries, Duration idleEviction, LongSupplier nanoClock) {
        if (maxEntries <= 0) {
            throw new IllegalArgumentException("maxEntries must be positive");
        }
        if (idleEviction == null || idleEviction.isZero() || idleEviction.isNegative()) {
            throw new IllegalArgumentException("idleEviction must be positive");
        }
        this.maxEntries = maxEntries;
        this.idleNanos = idleEviction.toNanos();
        this.nanoClock = nanoClock;
    }

    public long now() {
        return nanoClock.getAsLong();
    }

    /** Returns the entry for the key, creating it when absent. Returns null (store full) when it cannot be created. */
    public V getOrCreate(String key, Supplier<V> factory) {
        V existing = map.get(key);
        if (existing != null) {
            return existing;
        }
        synchronized (createLock) {
            existing = map.get(key);
            if (existing != null) {
                return existing;
            }
            if (map.size() >= maxEntries) {
                evict(Math.max(1, maxEntries / 100));
                if (map.size() >= maxEntries) {
                    return null;
                }
            }
            V created = factory.get();
            map.put(key, created);
            return created;
        }
    }

    /** Removes the entry only if it is still the mapped value. */
    public void remove(String key, V value) {
        map.remove(key, value);
    }

    /** Evicts every evictable entry. Returns how many were removed. */
    public int evictExpired() {
        synchronized (createLock) {
            return evict(Integer.MAX_VALUE);
        }
    }

    public int size() {
        return map.size();
    }

    // Caller holds createLock.
    private int evict(int limit) {
        long now = nanoClock.getAsLong();
        List<Map.Entry<String, V>> candidates = new ArrayList<>();
        for (Map.Entry<String, V> entry : map.entrySet()) {
            if (entry.getValue().isEvictable(now, idleNanos)) {
                candidates.add(entry);
            }
        }
        candidates.sort(Comparator.comparingLong(e -> e.getValue().lastAccessNanos()));
        int removed = 0;
        for (Map.Entry<String, V> candidate : candidates) {
            if (removed >= limit) {
                break;
            }
            V value = candidate.getValue();
            if (value.retireIfEvictable(now, idleNanos)) {
                map.remove(candidate.getKey(), value);
                removed++;
            }
        }
        return removed;
    }
}
