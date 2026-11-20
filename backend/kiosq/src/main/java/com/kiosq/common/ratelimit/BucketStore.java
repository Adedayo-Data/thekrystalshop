package com.kiosq.common.ratelimit;

import java.time.Duration;
import java.util.function.LongSupplier;

import com.kiosq.common.ratelimit.RateLimitRule.Limit;

/** Bounded store of token buckets. The key is {@code ruleScope + ":" + subject}. */
public final class BucketStore {

    public enum Status { ADMITTED, DENIED, STORE_FULL }

    public record Admission(Status status, long retryAfterSeconds) {

        static final Admission ADMITTED = new Admission(Status.ADMITTED, 0);
        static final Admission STORE_FULL = new Admission(Status.STORE_FULL, 0);

        public boolean admitted() {
            return status == Status.ADMITTED;
        }
    }

    private final BoundedStore<TokenBucket> store;

    public BucketStore(int maxBuckets, Duration idleEviction, LongSupplier nanoClock) {
        this.store = new BoundedStore<>(maxBuckets, idleEviction, nanoClock);
    }

    public Admission tryConsume(String key, Limit limit) {
        while (true) {
            TokenBucket bucket = store.getOrCreate(key, () -> new TokenBucket(limit.capacity(), limit.period(), store.now()));
            if (bucket == null) {
                return Admission.STORE_FULL;
            }
            TokenBucket.Result result = bucket.tryConsume(store.now());
            switch (result.status()) {
                case ADMITTED:
                    return Admission.ADMITTED;
                case DENIED:
                    return new Admission(Status.DENIED, result.retryAfterSeconds());
                case RETIRED:
                    store.remove(key, bucket);
                    break;
            }
        }
    }

    public int evictExpired() {
        return store.evictExpired();
    }

    public int size() {
        return store.size();
    }
}
