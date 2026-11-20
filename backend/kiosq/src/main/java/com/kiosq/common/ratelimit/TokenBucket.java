package com.kiosq.common.ratelimit;

import java.time.Duration;

/**
 * Token bucket with integer arithmetic only. Credit is kept in token-nanoseconds: one token costs
 * {@code periodNanos} units and the bucket gains {@code capacity} units per elapsed nanosecond.
 * Refill is lazy. Every method is synchronized on the bucket.
 */
public final class TokenBucket implements Expirable {

    public enum Status { ADMITTED, DENIED, RETIRED }

    public record Result(Status status, long retryAfterNanos) {

        static final Result ADMITTED = new Result(Status.ADMITTED, 0);
        static final Result RETIRED = new Result(Status.RETIRED, 0);

        /** Whole seconds for the Retry-After header, never less than 1. */
        public long retryAfterSeconds() {
            long seconds = retryAfterNanos / 1_000_000_000L + (retryAfterNanos % 1_000_000_000L == 0 ? 0 : 1);
            return Math.max(1, seconds);
        }
    }

    private final long capacity;
    private final long periodNanos;
    private final long fullUnits;

    private long available;
    private long lastRefillNanos;
    private long lastAccessNanos;
    private boolean retired;

    /** Starts full. Throws ArithmeticException when {@code capacity * period} overflows a long. */
    public TokenBucket(int capacity, Duration period, long nowNanos) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        if (period == null || period.isZero() || period.isNegative()) {
            throw new IllegalArgumentException("period must be positive");
        }
        this.capacity = capacity;
        this.periodNanos = period.toNanos();
        this.fullUnits = Math.multiplyExact(this.capacity, this.periodNanos);
        this.available = fullUnits;
        this.lastRefillNanos = nowNanos;
        this.lastAccessNanos = nowNanos;
    }

    public synchronized Result tryConsume(long nowNanos) {
        if (retired) {
            return Result.RETIRED;
        }
        refill(nowNanos);
        lastAccessNanos = nowNanos;
        if (available >= periodNanos) {
            available -= periodNanos;
            return Result.ADMITTED;
        }
        long missing = periodNanos - available;
        long waitNanos = missing / capacity + (missing % capacity == 0 ? 0 : 1);
        return new Result(Status.DENIED, waitNanos);
    }

    public synchronized boolean isFull(long nowNanos) {
        refill(nowNanos);
        return available >= fullUnits;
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
        refill(nowNanos);
        return available >= fullUnits || nowNanos - lastAccessNanos >= idleNanos;
    }

    private void refill(long nowNanos) {
        long elapsed = Math.max(0, Math.min(nowNanos - lastRefillNanos, periodNanos));
        if (nowNanos > lastRefillNanos) {
            lastRefillNanos = nowNanos;
        }
        if (elapsed > 0) {
            long gain = elapsed * capacity; // elapsed <= periodNanos, so gain <= fullUnits: no overflow
            available = gain >= fullUnits - available ? fullUnits : available + gain;
        }
    }
}
