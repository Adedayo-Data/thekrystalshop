package com.kiosq.common.ratelimit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * Counts login attempts per identifier. {@link #reserve} records the attempt before any password comparison, so
 * concurrent requests cannot exceed the limit. A success calls {@link #clear}; a non-401 failure calls
 * {@link #refund}. Keys are SHA-256 hashes, and nothing about identifiers is logged.
 */
public final class LoginThrottle {

    public enum Realm { SELLER, ADMIN }

    public record Reservation(boolean allowed, long retryAfterSeconds, String hashedKey) {
    }

    /** Retry-After used when the store is full and nothing can be evicted. */
    static final long STORE_FULL_RETRY_SECONDS = 60;

    private static final int MAX_RETRIES = 3;

    private final int maxFailures;
    private final long windowNanos;
    private final BoundedStore<Entry> store;

    public LoginThrottle(int maxFailures, Duration window, int maxEntries, Duration idleEviction,
                         LongSupplier nanoClock) {
        if (maxFailures <= 0) {
            throw new IllegalArgumentException("maxFailures must be positive");
        }
        if (window == null || window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException("window must be positive");
        }
        this.maxFailures = maxFailures;
        this.windowNanos = window.toNanos();
        this.store = new BoundedStore<>(maxEntries, idleEviction, nanoClock);
    }

    /** Atomic: admits and records the attempt, or denies with the time until the oldest attempt leaves the window. */
    public Reservation reserve(Realm realm, String identifierKey) {
        String hashed = hash(realm, identifierKey);
        for (int i = 0; i < MAX_RETRIES; i++) {
            Entry entry = store.getOrCreate(hashed, () -> new Entry(store.now()));
            if (entry == null) {
                return new Reservation(false, STORE_FULL_RETRY_SECONDS, hashed);
            }
            Reservation result = entry.reserve(store.now(), hashed);
            if (result != null) {
                return result;
            }
            store.remove(hashed, entry); // entry was retired by eviction: use a fresh one
        }
        return new Reservation(false, STORE_FULL_RETRY_SECONDS, hashed);
    }

    /** Successful login: drops every recorded attempt of the key. */
    public void clear(Reservation r) {
        Entry entry = existing(r);
        if (entry != null) {
            entry.clear(store.now());
        }
    }

    /** Non-401 failure: gives back one attempt. */
    public void refund(Reservation r) {
        Entry entry = existing(r);
        if (entry != null) {
            entry.refund(store.now());
        }
    }

    /** Removes entries that hold nothing useful. Called by the scheduled cleanup. */
    public int evictExpired() {
        return store.evictExpired();
    }

    public int size() {
        return store.size();
    }

    private Entry existing(Reservation r) {
        if (r == null || !r.allowed()) {
            return null;
        }
        // BoundedStore has no plain lookup. If the entry was evicted, this makes an empty one, which is harmless
        // (it holds no attempts, so it is evictable at once). Null when the store is full.
        return store.getOrCreate(r.hashedKey(), () -> new Entry(store.now()));
    }

    private static String hash(Realm realm, String identifierKey) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest((realm.name() + ":" + identifierKey).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private final class Entry implements Expirable {

        private final List<Long> attempts = new ArrayList<>();
        private long lastAccessNanos;
        private boolean retired;

        Entry(long nowNanos) {
            this.lastAccessNanos = nowNanos;
        }

        /** Returns null when the entry is retired. */
        synchronized Reservation reserve(long now, String hashed) {
            if (retired) {
                return null;
            }
            lastAccessNanos = now;
            prune(now);
            if (attempts.size() < maxFailures) {
                attempts.add(now);
                return new Reservation(true, 0, hashed);
            }
            long waitNanos = attempts.get(0) + windowNanos - now;
            long seconds = waitNanos / 1_000_000_000L + (waitNanos % 1_000_000_000L > 0 ? 1 : 0);
            return new Reservation(false, Math.max(1, seconds), hashed);
        }

        synchronized void clear(long now) {
            if (!retired) {
                lastAccessNanos = now;
                attempts.clear();
            }
        }

        synchronized void refund(long now) {
            if (!retired) {
                lastAccessNanos = now;
                if (!attempts.isEmpty()) {
                    attempts.remove(attempts.size() - 1);
                }
            }
        }

        private void prune(long now) {
            attempts.removeIf(t -> now - t >= windowNanos);
        }

        @Override
        public synchronized long lastAccessNanos() {
            return lastAccessNanos;
        }

        @Override
        public synchronized boolean isEvictable(long nowNanos, long idleNanos) {
            return !retired && evictableLocked(nowNanos, idleNanos);
        }

        @Override
        public synchronized boolean retireIfEvictable(long nowNanos, long idleNanos) {
            if (retired) {
                return false;
            }
            if (evictableLocked(nowNanos, idleNanos)) {
                retired = true;
                return true;
            }
            return false;
        }

        private boolean evictableLocked(long nowNanos, long idleNanos) {
            prune(nowNanos);
            return attempts.isEmpty() || nowNanos - lastAccessNanos >= idleNanos;
        }
    }
}
