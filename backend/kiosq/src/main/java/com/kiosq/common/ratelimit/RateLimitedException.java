package com.kiosq.common.ratelimit;

import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;

/** Thrown when a rate limit or login throttle is exceeded. Carries the seconds the caller should wait. */
public class RateLimitedException extends ApiException {

    private final long retryAfterSeconds;

    public RateLimitedException(long retryAfterSeconds) {
        super(ErrorCode.RATE_LIMITED);
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

    /** Always at least 1. */
    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
