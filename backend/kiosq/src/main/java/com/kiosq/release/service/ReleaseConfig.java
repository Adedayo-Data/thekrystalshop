package com.kiosq.release.service;

import java.time.Duration;

/** Release settings. Defaults: 3 confirmation requests, 6 hours apart. */
public record ReleaseConfig(int maxRequests, Duration interval) {

    public static final int DEFAULT_MAX_REQUESTS = 3;
    public static final Duration DEFAULT_INTERVAL = Duration.ofHours(6);

    public ReleaseConfig {
        if (maxRequests < 0) {
            throw new IllegalArgumentException("maxRequests must not be negative");
        }
        if (interval == null || interval.isNegative()) {
            throw new IllegalArgumentException("interval must not be negative");
        }
    }

    public static ReleaseConfig defaults() {
        return new ReleaseConfig(DEFAULT_MAX_REQUESTS, DEFAULT_INTERVAL);
    }
}
