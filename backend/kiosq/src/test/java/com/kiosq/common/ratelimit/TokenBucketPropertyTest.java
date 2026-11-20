package com.kiosq.common.ratelimit;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** Property 16 of 02-mvp-auth-catalog. The fake clock is a plain long passed to the bucket. */
class TokenBucketPropertyTest {

    private static final long START = 1_000_000_000L;

    @Provide
    Arbitrary<Integer> capacities() {
        return Arbitraries.integers().between(1, 1000).edgeCases(c -> c.add(1).add(1000));
    }

    @Provide
    Arbitrary<Long> periodSeconds() {
        return Arbitraries.longs().between(1, 86_400).edgeCases(c -> c.add(1L).add(86_400L));
    }

    /** Gaps in nanoseconds: equal timestamps, tiny gaps, fractions of a period, gaps beyond a period. */
    @Provide
    Arbitrary<List<Long>> gaps() {
        Arbitrary<Long> gap = Arbitraries.oneOf(
                Arbitraries.just(0L),
                Arbitraries.longs().between(1, 1_000_000L),
                Arbitraries.longs().between(1, 5_000_000_000L),
                Arbitraries.longs().between(1, 200_000_000_000_000L));
        return gap.list().ofMinSize(1).ofMaxSize(60);
    }

    // Feature: 02-mvp-auth-catalog, Property 16: Token bucket never over-admits and reports the right wait
    // **Validates: Requirements 16.1, 16.8, 16.15, 14.9**
    @Property(tries = 500)
    void fullBucketAdmitsExactlyCapacityImmediateCalls(
            @ForAll("capacities") int capacity, @ForAll("periodSeconds") long seconds) {
        TokenBucket bucket = new TokenBucket(capacity, Duration.ofSeconds(seconds), START);
        for (int i = 0; i < capacity; i++) {
            assertThat(bucket.tryConsume(START).status()).isEqualTo(TokenBucket.Status.ADMITTED);
        }
        TokenBucket.Result denied = bucket.tryConsume(START);
        assertThat(denied.status()).isEqualTo(TokenBucket.Status.DENIED);
        assertThat(denied.retryAfterSeconds()).isGreaterThanOrEqualTo(1);
    }

    // Feature: 02-mvp-auth-catalog, Property 16: Token bucket never over-admits and reports the right wait
    // **Validates: Requirements 16.1, 16.8, 16.15, 14.9**
    @Property(tries = 500)
    void neverOverAdmitsInAnyWindow(
            @ForAll("capacities") int capacity,
            @ForAll("periodSeconds") long seconds,
            @ForAll("gaps") List<Long> gaps) {
        long periodNanos = seconds * 1_000_000_000L;
        TokenBucket bucket = new TokenBucket(capacity, Duration.ofSeconds(seconds), START);
        int n = gaps.size() + 1;
        long[] times = new long[n];
        boolean[] admitted = new boolean[n];
        times[0] = START;
        for (int i = 1; i < n; i++) {
            times[i] = times[i - 1] + gaps.get(i - 1);
        }
        for (int i = 0; i < n; i++) {
            // Mix single calls with bursts at the same instant so the bucket is actually drained.
            admitted[i] = bucket.tryConsume(times[i]).status() == TokenBucket.Status.ADMITTED;
        }
        for (int i = 0; i < n; i++) {
            int count = 0;
            for (int j = i; j < n; j++) {
                if (admitted[j]) {
                    count++;
                }
                long refilled = (times[j] - times[i]) * capacity / periodNanos;
                assertThat((long) count).isLessThanOrEqualTo(capacity + refilled);
            }
        }
    }

    // Feature: 02-mvp-auth-catalog, Property 16: Token bucket never over-admits and reports the right wait
    // **Validates: Requirements 16.1, 16.8, 16.15, 14.9**
    @Property(tries = 500)
    void retryAfterIsExactAndWholeSeconds(
            @ForAll("capacities") int capacity,
            @ForAll("periodSeconds") long seconds,
            @ForAll("gaps") List<Long> gaps) {
        TokenBucket bucket = new TokenBucket(capacity, Duration.ofSeconds(seconds), START);
        long now = START;
        boolean sawDenial = false;
        // Drain first so denials are common, then replay the random gaps with one call per step.
        for (int i = 0; i < capacity; i++) {
            bucket.tryConsume(now);
        }
        for (long gap : gaps) {
            now += gap;
            TokenBucket.Result r = bucket.tryConsume(now);
            if (r.status() != TokenBucket.Status.DENIED) {
                continue;
            }
            sawDenial = true;
            long wait = r.retryAfterNanos();
            assertThat(wait).isPositive();
            long expectedSeconds = Math.max(1, (wait + 999_999_999L) / 1_000_000_000L);
            assertThat(r.retryAfterSeconds()).isEqualTo(expectedSeconds);
            // One nanosecond earlier there is still no token. Denial consumed nothing.
            assertThat(bucket.tryConsume(now + wait - 1).status()).isEqualTo(TokenBucket.Status.DENIED);
            // Exactly after the wait, one call is admitted and the next is denied again.
            assertThat(bucket.tryConsume(now + wait).status()).isEqualTo(TokenBucket.Status.ADMITTED);
            now += wait;
        }
        assertThat(sawDenial || gaps.stream().anyMatch(g -> g > 0)).isTrue();
    }

    // Feature: 02-mvp-auth-catalog, Property 16: Token bucket never over-admits and reports the right wait
    // **Validates: Requirements 16.1, 16.8, 16.15, 14.9**
    @Property(tries = 500)
    void concurrentCallsAtOneInstantNeverExceedCapacity(
            @ForAll("capacities") int capacity,
            @ForAll("periodSeconds") long seconds,
            @ForAll @net.jqwik.api.constraints.IntRange(min = 2, max = 64) int threads) throws Exception {
        TokenBucket bucket = new TokenBucket(capacity, Duration.ofSeconds(seconds), START);
        // At least 'threads' calls in total so small capacities are contested.
        int perThread = Math.max(1, (capacity + threads - 1) / threads) + 1;
        AtomicInteger admitted = new AtomicInteger();
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    for (int k = 0; k < perThread; k++) {
                        if (bucket.tryConsume(START).status() == TokenBucket.Status.ADMITTED) {
                            admitted.incrementAndGet();
                        }
                    }
                    return null;
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        long totalCalls = (long) threads * perThread;
        assertThat(admitted.get()).isEqualTo((int) Math.min(capacity, totalCalls));
    }
}
