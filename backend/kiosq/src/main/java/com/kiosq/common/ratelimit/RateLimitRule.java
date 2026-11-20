package com.kiosq.common.ratelimit;

import java.time.Duration;
import java.util.List;

/**
 * One rate-limit rule. A request matches at most one rule. Every scope is consumed in order.
 *
 * @param id          rule id, for example {@code auth}
 * @param method      HTTP method, or {@code null} for any method
 * @param pathPattern Spring path pattern, for example {@code /api/v1/auth/**}
 * @param scopes      the buckets consumed, in order
 */
public record RateLimitRule(String id, String method, String pathPattern, List<ScopedLimit> scopes) {

    public enum Scope { CLIENT_IP, ORDER_ID }

    /** A limit refills continuously at {@code capacity / period}. The bucket starts full. */
    public record Limit(int capacity, Duration period) {
        public Limit {
            if (capacity <= 0) {
                throw new IllegalArgumentException("capacity must be positive");
            }
            if (period == null || period.isZero() || period.isNegative()) {
                throw new IllegalArgumentException("period must be positive");
            }
            // Fails when capacity * period in nanoseconds would overflow a long.
            Math.multiplyExact((long) capacity, period.toNanos());
        }
    }

    public record ScopedLimit(Scope scope, Limit limit) {}

    public RateLimitRule {
        scopes = List.copyOf(scopes);
    }
}
