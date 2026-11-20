package com.kiosq.common.ratelimit;

/**
 * An entry held by a {@link BoundedStore}. All times are monotonic nanoseconds from the store's clock.
 */
public interface Expirable {

    /** Last time the entry was used by a caller. */
    long lastAccessNanos();

    /** True when dropping the entry loses nothing, or it has been idle for at least {@code idleNanos}. */
    boolean isEvictable(long nowNanos, long idleNanos);

    /**
     * Atomically (under the entry's own lock) checks {@link #isEvictable} and, when true, marks the entry retired
     * so that late callers holding it cannot use it. Returns true when the entry was retired.
     */
    boolean retireIfEvictable(long nowNanos, long idleNanos);
}
