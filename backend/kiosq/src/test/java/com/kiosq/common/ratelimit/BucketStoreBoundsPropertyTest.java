package com.kiosq.common.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.kiosq.common.ratelimit.RateLimitRule.Limit;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.SplittableRandom;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;

/**
 * The bucket store never holds more than its cap, STORE_FULL appears only when nothing can be evicted, and an
 * evicted key that comes back behaves exactly like a never-evicted key. The oracle is an unbounded map of plain
 * token-nanosecond accounts written here, independent of TokenBucket. The idle eviction time is never shorter
 * than the refill period, so an idle-evicted bucket would also have refilled to full.
 */
class BucketStoreBoundsPropertyTest {

    private static final long SECOND = 1_000_000_000L;

    /** Reference account for one key: credit in token-nanoseconds, refilled lazily. */
    private static final class Account {
        final long capacity;
        final long period;
        final long full;
        long units;
        long last;

        Account(long capacity, long period, long now) {
            this.capacity = capacity;
            this.period = period;
            this.full = capacity * period;
            this.units = full;
            this.last = now;
        }

        /** Returns 0 when admitted, otherwise the wait in whole seconds (at least 1). */
        long consume(long now) {
            if (now > last) {
                long elapsed = Math.min(now - last, period);
                units = Math.min(full, units + elapsed * capacity);
                last = now;
            }
            if (units >= period) {
                units -= period;
                return 0;
            }
            long missing = period - units;
            long waitNanos = (missing + capacity - 1) / capacity;
            return Math.max(1, (waitNanos + SECOND - 1) / SECOND);
        }
    }

    // Feature: 02-mvp-auth-catalog, Property 17: Bucket store is bounded and eviction loses nothing
    // **Validates: Requirements 16.13, 16.14**
    @Property(tries = 200)
    void storeIsBoundedAndEvictionLosesNothing(
            @ForAll @LongRange(min = 0, max = Long.MAX_VALUE - 1) long seed,
            @ForAll @IntRange(min = 1, max = 8) int cap,
            @ForAll @IntRange(min = 1, max = 5) int capacity,
            @ForAll @IntRange(min = 1, max = 60) int periodSeconds,
            @ForAll @IntRange(min = 0, max = 600) int extraIdleSeconds,
            @ForAll @IntRange(min = 1, max = 4) int keyFactor,
            @ForAll @IntRange(min = 1, max = 25_000) int events) {

        long[] clock = {1_000L * SECOND};
        Duration period = Duration.ofSeconds(periodSeconds);
        Duration idle = Duration.ofSeconds(periodSeconds + extraIdleSeconds);
        Limit limit = new Limit(capacity, period);
        BucketStore store = new BucketStore(cap, idle, () -> clock[0]);
        Map<String, Account> oracle = new HashMap<>();
        SplittableRandom random = new SplittableRandom(seed);
        int keyPool = cap * keyFactor + 1;
        long idleNanos = idle.toNanos();

        for (int i = 0; i < events; i++) {
            int mode = random.nextInt(10);
            if (mode < 3) {
                // nothing: same instant
            } else if (mode < 8) {
                clock[0] += random.nextLong(0, periodSeconds * SECOND / Math.max(1, capacity) + 1);
            } else if (mode < 9) {
                clock[0] += random.nextLong(0, periodSeconds * SECOND + 1);
            } else {
                clock[0] += random.nextLong(0, idleNanos * 2 + 1);
            }
            String key = "k" + random.nextInt(keyPool);
            int sizeBefore = store.size();

            BucketStore.Admission admission = store.tryConsume(key, limit);

            assertThat(store.size()).as("store size after event %d", i).isLessThanOrEqualTo(cap);

            if (admission.status() == BucketStore.Status.STORE_FULL) {
                // Strict cap: full, and nothing at all is evictable at this instant.
                assertThat(sizeBefore).isEqualTo(cap);
                assertThat(store.evictExpired()).as("evictable entries left when STORE_FULL").isZero();
                assertThat(store.size()).isEqualTo(cap);
                continue;
            }

            Account account = oracle.computeIfAbsent(key, k -> new Account(capacity, period.toNanos(), clock[0]));
            long expectedWait = account.consume(clock[0]);
            if (expectedWait == 0) {
                assertThat(admission.status()).as("event %d key %s", i, key).isEqualTo(BucketStore.Status.ADMITTED);
            } else {
                assertThat(admission.status()).as("event %d key %s", i, key).isEqualTo(BucketStore.Status.DENIED);
                assertThat(admission.retryAfterSeconds()).isEqualTo(expectedWait);
            }

            if (i % 97 == 0) {
                // A scheduled sweep never takes the store over the cap and never changes later answers.
                store.evictExpired();
                assertThat(store.size()).isLessThanOrEqualTo(cap);
            }
        }
    }
}
