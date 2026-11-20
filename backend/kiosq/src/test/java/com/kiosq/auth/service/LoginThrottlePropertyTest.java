package com.kiosq.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kiosq.auth.entity.Admin;
import com.kiosq.auth.repository.AdminRepository;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.common.ratelimit.LoginThrottle;
import com.kiosq.common.ratelimit.LoginThrottle.Realm;
import com.kiosq.common.ratelimit.RateLimitedException;
import com.kiosq.seller.entity.Seller;
import com.kiosq.seller.repository.SellerRepository;
import com.kiosq.seller.service.SellerAccountService;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tuple;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Property 22: Login throttle. AuthService is driven with a fake clock, the real LoginThrottle and a spy encoder.
 * The oracle is a plain per-key list of attempt times written here. No Spring context and no database.
 *
 * <p><b>Validates: Requirements 2.14, 16.18, 16.19, 16.20, 16.21, 16.22, 16.23, 16.24, 16.25, 16.26, 14.13</b>
 */
class LoginThrottlePropertyTest {

    private static final long MS = 1_000_000L;
    private static final long MINUTE = 60_000L * MS;
    private static final Duration WINDOW = Duration.ofMinutes(15);
    private static final long WINDOW_NANOS = WINDOW.toNanos();
    private static final int MAX = 10;
    private static final String CORRECT = "correct-horse-1";
    private static final String WRONG = "wrong-password-9";
    private static final ObjectMapper JSON = new ObjectMapper();

    // ---- identifiers --------------------------------------------------------------------------------------

    /** An identifier as typed, the throttle key it must map to, and whether an account with it exists. */
    record Ident(Realm realm, String raw, String key, boolean known) {
        String mapKey() {
            return realm + ":" + key;
        }
    }

    private static final Ident ADA = new Ident(Realm.SELLER, "ada@kiosq.test", "ada@kiosq.test", true);
    private static final Ident ADA_PADDED = new Ident(Realm.SELLER, "  Ada@Kiosq.Test ", "ada@kiosq.test", true);
    private static final Ident PHONE = new Ident(Realm.SELLER, "0803 123 4567", "08031234567", true);
    private static final Ident PHONE_INTL = new Ident(Realm.SELLER, "+2348031234567", "+2348031234567", false);
    private static final Ident GHOST = new Ident(Realm.SELLER, "ghost@kiosq.test", "ghost@kiosq.test", false);
    private static final Ident GHOST_PHONE = new Ident(Realm.SELLER, "0903 000 0000", "09030000000", false);
    private static final Ident JUNK = new Ident(Realm.SELLER, "not-an-identifier", "invalid-identifier", false);
    private static final Ident JUNK_NUMBER = new Ident(Realm.SELLER, "12345", "invalid-identifier", false);
    private static final Ident BOSS = new Ident(Realm.ADMIN, "boss@kiosq.test", "boss@kiosq.test", true);
    private static final Ident BOSS_PADDED = new Ident(Realm.ADMIN, " BOSS@kiosq.test", "boss@kiosq.test", true);
    private static final Ident GHOST_ADMIN = new Ident(Realm.ADMIN, "ghost@kiosq.test", "ghost@kiosq.test", false);
    private static final Ident JUNK_ADMIN = new Ident(Realm.ADMIN, "not-an-email", "not-an-email", false);

    private static final List<Ident> POOL = List.of(ADA, ADA_PADDED, PHONE, PHONE_INTL, GHOST, GHOST_PHONE, JUNK,
            JUNK_NUMBER, BOSS, BOSS_PADDED, GHOST_ADMIN, JUNK_ADMIN);
    private static final List<Ident> HOT = List.of(ADA_PADDED, GHOST, JUNK);

    enum Pw { CORRECT, WRONG, BLANK_PASSWORD, BLANK_IDENTIFIER, LONG_IDENTIFIER, NOT_AN_OBJECT }

    record Step(long advanceMillis, Ident ident, Pw pw) {
    }

    @Provide
    Arbitrary<List<Step>> steps() {
        Arbitrary<Long> advance = Arbitraries.frequencyOf(
                Tuple.of(29, Arbitraries.longs().between(0, 2_000)),
                Tuple.of(1, Arbitraries.longs().between(0, 30 * 60_000L)));
        Arbitrary<Ident> ident = Arbitraries.frequencyOf(
                Tuple.of(9, Arbitraries.of(HOT)), Tuple.of(1, Arbitraries.of(POOL)));
        Arbitrary<Pw> pw = Arbitraries.of(Pw.WRONG, Pw.WRONG, Pw.WRONG, Pw.WRONG, Pw.WRONG, Pw.WRONG, Pw.CORRECT,
                Pw.CORRECT, Pw.BLANK_PASSWORD, Pw.BLANK_IDENTIFIER, Pw.LONG_IDENTIFIER, Pw.NOT_AN_OBJECT);
        return Combinators.combine(advance, ident, pw).as(Step::new).list().ofMinSize(40).ofMaxSize(150);
    }

    // ---- harness ------------------------------------------------------------------------------------------

    enum Kind { SUCCESS, UNAUTHORIZED, VALIDATION, RATE_LIMITED }

    record Outcome(Kind kind, long retryAfter) {
    }

    /** AuthService wired to a fake clock, a spy encoder and counting repositories. */
    static final class Harness {
        final AtomicLong clock = new AtomicLong(7_000_000_000_000L);
        final AtomicInteger matches = new AtomicInteger();
        final AtomicInteger lookups = new AtomicInteger();
        volatile RuntimeException failOnMatch;
        volatile RuntimeException failOnLookup;
        final LoginThrottle throttle;
        final AuthService service;

        Harness(int cap) {
            PasswordEncoder spy = new PasswordEncoder() {
                @Override
                public String encode(CharSequence raw) {
                    return "H:" + raw;
                }

                @Override
                public boolean matches(CharSequence raw, String encoded) {
                    matches.incrementAndGet();
                    RuntimeException e = failOnMatch;
                    if (e != null) {
                        failOnMatch = null;
                        throw e;
                    }
                    return encoded.equals("H:" + raw);
                }
            };
            Seller ada = new Seller(UUID.randomUUID(), "ada@kiosq.test", "H:" + CORRECT, "Ada", "Ada Store",
                    "08031234567");
            Admin boss = new Admin(UUID.randomUUID(), "boss@kiosq.test", "H:" + CORRECT);
            SellerRepository sellers = mock(SellerRepository.class);
            when(sellers.findByEmailLower(any())).thenAnswer(inv -> {
                lookup();
                return "ada@kiosq.test".equals(inv.getArgument(0)) ? Optional.of(ada) : Optional.empty();
            });
            when(sellers.findByWhatsappPhone(any())).thenAnswer(inv -> {
                lookup();
                return "08031234567".equals(inv.getArgument(0)) ? Optional.of(ada) : Optional.empty();
            });
            AdminRepository admins = mock(AdminRepository.class);
            when(admins.findByEmailLower(any())).thenAnswer(inv -> {
                lookup();
                return "boss@kiosq.test".equals(inv.getArgument(0)) ? Optional.of(boss) : Optional.empty();
            });
            JwtIssuer jwt = new JwtIssuer("0123456789abcdef0123456789abcdef0123", "PT24H", "PT8H",
                    Clock.systemUTC());
            throttle = new LoginThrottle(MAX, WINDOW, cap, Duration.ofHours(1), clock::get);
            service = new AuthService(mock(SellerAccountService.class), sellers, admins, spy, jwt, throttle);
        }

        private void lookup() {
            lookups.incrementAndGet();
            RuntimeException e = failOnLookup;
            if (e != null) {
                failOnLookup = null;
                throw e;
            }
        }

        void advanceMillis(long ms) {
            clock.addAndGet(ms * MS);
        }

        Outcome login(Ident id, Pw pw) {
            return call(id.realm(), body(id, pw));
        }

        Outcome login(Ident id, String password) {
            ObjectNode n = JSON.createObjectNode();
            n.put(id.realm() == Realm.SELLER ? "identifier" : "email", id.raw());
            n.put("password", password);
            return call(id.realm(), n);
        }

        Outcome call(Realm realm, JsonNode body) {
            try {
                if (realm == Realm.SELLER) {
                    service.loginSeller(body);
                } else {
                    service.loginAdmin(body);
                }
                return new Outcome(Kind.SUCCESS, 0);
            } catch (RateLimitedException e) {
                assertThat(e.getCode()).isEqualTo(ErrorCode.RATE_LIMITED);
                return new Outcome(Kind.RATE_LIMITED, e.getRetryAfterSeconds());
            } catch (ApiException e) {
                if (e.getCode() == ErrorCode.UNAUTHORIZED) {
                    return new Outcome(Kind.UNAUTHORIZED, 0);
                }
                assertThat(e.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                return new Outcome(Kind.VALIDATION, 0);
            }
        }

        static JsonNode body(Ident id, Pw pw) {
            if (pw == Pw.NOT_AN_OBJECT) {
                return JSON.createArrayNode().add("x");
            }
            ObjectNode n = JSON.createObjectNode();
            String loginField = id.realm() == Realm.SELLER ? "identifier" : "email";
            switch (pw) {
                case BLANK_IDENTIFIER -> n.put(loginField, "   ");
                case LONG_IDENTIFIER -> n.put(loginField, "a".repeat(255));
                default -> n.put(loginField, id.raw());
            }
            switch (pw) {
                case BLANK_PASSWORD -> n.put("password", "  ");
                case CORRECT -> n.put("password", CORRECT);
                default -> n.put("password", WRONG);
            }
            return n;
        }
    }

    private static long ceilSeconds(long nanos) {
        return Math.max(1, (nanos + 999_999_999L) / 1_000_000_000L);
    }

    private static String sha256(String s) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : d) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static Set<String> storedKeys(LoginThrottle throttle) throws Exception {
        Field storeField = LoginThrottle.class.getDeclaredField("store");
        storeField.setAccessible(true);
        Object store = storeField.get(throttle);
        Field mapField = store.getClass().getSuperclass() == Object.class
                ? store.getClass().getDeclaredField("map")
                : store.getClass().getSuperclass().getDeclaredField("map");
        mapField.setAccessible(true);
        return new HashSet<>(((ConcurrentHashMap<String, ?>) mapField.get(store)).keySet());
    }

    // ---- properties ---------------------------------------------------------------------------------------

    /**
     * Sequences over both realms: the oracle decides every outcome, Retry-After, matches and lookups. Covers the
     * 11th-attempt denial with the right password, success clearing, 400 consuming nothing, unknown accounts
     * behaving like known ones (same oracle for both), realm separation and window expiry.
     */
    @Property(tries = 200)
    void sequencesFollowTheOracle(@ForAll("steps") List<Step> steps) throws Exception {
        Harness h = new Harness(10_000);
        Map<String, ArrayDeque<Long>> model = new HashMap<>();
        Set<String> touched = new HashSet<>();
        for (Step s : steps) {
            h.advanceMillis(s.advanceMillis());
            long now = h.clock.get();
            int matchesBefore = h.matches.get();
            int lookupsBefore = h.lookups.get();
            Outcome out = h.login(s.ident(), s.pw());

            if (s.pw() != Pw.CORRECT && s.pw() != Pw.WRONG) {
                assertThat(out.kind()).isEqualTo(Kind.VALIDATION);
                assertThat(h.matches.get()).isEqualTo(matchesBefore);
                assertThat(h.lookups.get()).isEqualTo(lookupsBefore);
                continue;
            }
            String k = s.ident().mapKey();
            touched.add(k);
            ArrayDeque<Long> attempts = model.computeIfAbsent(k, x -> new ArrayDeque<>());
            attempts.removeIf(t -> now - t >= WINDOW_NANOS);
            if (attempts.size() >= MAX) {
                assertThat(out.kind()).isEqualTo(Kind.RATE_LIMITED);
                assertThat(out.retryAfter()).isEqualTo(ceilSeconds(attempts.peekFirst() + WINDOW_NANOS - now));
                assertThat(out.retryAfter()).isGreaterThanOrEqualTo(1);
                assertThat(h.matches.get()).isEqualTo(matchesBefore);
                assertThat(h.lookups.get()).isEqualTo(lookupsBefore);
            } else {
                attempts.addLast(now);
                assertThat(h.matches.get()).isEqualTo(matchesBefore + 1);
                if (s.ident().known() && s.pw() == Pw.CORRECT) {
                    assertThat(out.kind()).isEqualTo(Kind.SUCCESS);
                    attempts.clear();
                } else {
                    assertThat(out.kind()).isEqualTo(Kind.UNAUTHORIZED);
                }
            }
            assertThat(attempts.size()).isLessThanOrEqualTo(MAX);
        }
        Set<String> expected = new HashSet<>();
        for (String k : touched) {
            expected.add(sha256(k));
        }
        assertThat(storedKeys(h.throttle)).isEqualTo(expected);
    }

    /** The 10 attempts spread over the window, then the 11th at an arbitrary later time. */
    @Property(tries = 200)
    void eleventhAttemptWaitsUntilTheOldestLeavesTheWindow(
            @ForAll @IntRange(min = 0, max = 90_000) int gap1,
            @ForAll @IntRange(min = 0, max = 90_000) int gap2,
            @ForAll @IntRange(min = 0, max = 90_000) int gap3,
            @ForAll @LongRange(min = 0, max = 16 * 60_000L) long extraMillis,
            @ForAll boolean admin) {
        Harness h = new Harness(10_000);
        Ident id = admin ? BOSS : ADA;
        long first = h.clock.get();
        int[] gaps = {0, gap1, gap2, gap3, gap1, gap2, gap3, gap1, gap2, gap3};
        for (int gap : gaps) {
            h.advanceMillis(gap);
            assertThat(h.login(id, WRONG).kind()).isEqualTo(Kind.UNAUTHORIZED);
        }
        h.advanceMillis(extraMillis);
        long now = h.clock.get();
        int matchesBefore = h.matches.get();
        int lookupsBefore = h.lookups.get();
        Outcome out = h.login(id, CORRECT);
        if (now - first >= WINDOW_NANOS) {
            assertThat(out.kind()).isEqualTo(Kind.SUCCESS);
            assertThat(h.matches.get()).isEqualTo(matchesBefore + 1);
        } else {
            assertThat(out.kind()).isEqualTo(Kind.RATE_LIMITED);
            assertThat(out.retryAfter()).isEqualTo(ceilSeconds(first + WINDOW_NANOS - now));
            assertThat(h.matches.get()).isEqualTo(matchesBefore);
            assertThat(h.lookups.get()).isEqualTo(lookupsBefore);
        }
    }

    /** 2 to 64 threads on one key: exactly 10 comparisons happen, the rest are denied without any work. */
    @Property(tries = 200)
    void concurrentAttemptsOnOneKeyEvaluateAtMostTen(@ForAll @IntRange(min = 2, max = 64) int threads)
            throws Exception {
        Harness h = new Harness(10_000);
        int perThread = 12 / threads + 1;
        int total = threads * perThread;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<List<Outcome>>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    List<Outcome> outs = new ArrayList<>();
                    for (int i = 0; i < perThread; i++) {
                        outs.add(h.login(GHOST, WRONG));
                    }
                    return outs;
                }));
            }
            start.countDown();
            int unauthorized = 0;
            int limited = 0;
            for (Future<List<Outcome>> f : futures) {
                for (Outcome o : f.get(30, TimeUnit.SECONDS)) {
                    if (o.kind() == Kind.UNAUTHORIZED) {
                        unauthorized++;
                    } else if (o.kind() == Kind.RATE_LIMITED) {
                        limited++;
                        assertThat(o.retryAfter()).isEqualTo(WINDOW.toSeconds());
                    }
                }
            }
            assertThat(h.matches.get()).isEqualTo(MAX);
            assertThat(h.lookups.get()).isEqualTo(MAX);
            assertThat(unauthorized).isEqualTo(MAX);
            assertThat(limited).isEqualTo(total - MAX);
        } finally {
            pool.shutdownNow();
        }
    }

    /** A failure after the reservation (encoder or repository) gives the attempt back. */
    @Property(tries = 200)
    void exceptionAfterReserveRefundsTheAllowance(@ForAll @IntRange(min = 0, max = 9) int before,
                                                  @ForAll boolean inEncoder, @ForAll boolean admin) {
        Harness h = new Harness(10_000);
        Ident id = admin ? BOSS : ADA;
        for (int i = 0; i < before; i++) {
            assertThat(h.login(id, WRONG).kind()).isEqualTo(Kind.UNAUTHORIZED);
        }
        RuntimeException boom = new IllegalStateException("db down");
        if (inEncoder) {
            h.failOnMatch = boom;
        } else {
            h.failOnLookup = boom;
        }
        assertThatThrownBy(() -> h.login(id, WRONG)).isSameAs(boom);
        for (int i = before; i < MAX; i++) {
            assertThat(h.login(id, WRONG).kind()).isEqualTo(Kind.UNAUTHORIZED);
        }
        int matchesBefore = h.matches.get();
        assertThat(h.login(id, CORRECT).kind()).isEqualTo(Kind.RATE_LIMITED);
        assertThat(h.matches.get()).isEqualTo(matchesBefore);
    }

    /** Success after failures clears the key; the full allowance is available again. */
    @Property(tries = 200)
    void successClearsTheKey(@ForAll @IntRange(min = 0, max = 9) int failures, @ForAll boolean admin) {
        Harness h = new Harness(10_000);
        Ident idForLogin = admin ? BOSS_PADDED : PHONE;
        for (int i = 0; i < failures; i++) {
            assertThat(h.login(idForLogin, WRONG).kind()).isEqualTo(Kind.UNAUTHORIZED);
        }
        assertThat(h.login(idForLogin, CORRECT).kind()).isEqualTo(Kind.SUCCESS);
        for (int i = 0; i < MAX; i++) {
            assertThat(h.login(idForLogin, WRONG).kind()).isEqualTo(Kind.UNAUTHORIZED);
        }
        assertThat(h.login(idForLogin, CORRECT).kind()).isEqualTo(Kind.RATE_LIMITED);
    }

    /** Store cap: never exceeded, denial with nothing evictable, oldest expired entry evicted first. */
    @Property(tries = 200)
    void storeNeverExceedsItsCapAndEvictsOldestFirst(@ForAll @IntRange(min = 1, max = 8) int cap,
                                                     @ForAll @IntRange(min = 1, max = 8) int expiredCount)
            throws Exception {
        int expired = Math.min(expiredCount, cap);
        Harness h = new Harness(cap);
        List<Ident> idents = new ArrayList<>();
        for (int i = 0; i < cap; i++) {
            Ident id = new Ident(Realm.SELLER, "u" + i + "@kiosq.test", "u" + i + "@kiosq.test", false);
            idents.add(id);
            assertThat(h.login(id, WRONG).kind()).isEqualTo(Kind.UNAUTHORIZED);
            h.clock.addAndGet(MINUTE);
        }
        assertThat(h.throttle.size()).isEqualTo(cap);

        // Every entry still holds a live attempt, so nothing can be evicted and a new key is denied untouched.
        Ident extra = new Ident(Realm.SELLER, "extra@kiosq.test", "extra@kiosq.test", false);
        int matchesBefore = h.matches.get();
        int lookupsBefore = h.lookups.get();
        Outcome denied = h.login(extra, CORRECT);
        assertThat(denied.kind()).isEqualTo(Kind.RATE_LIMITED);
        assertThat(denied.retryAfter()).isEqualTo(60L);
        assertThat(h.matches.get()).isEqualTo(matchesBefore);
        assertThat(h.lookups.get()).isEqualTo(lookupsBefore);
        assertThat(h.throttle.size()).isEqualTo(cap);

        // Attempt i was made at minute i. Move to the point where exactly the first `expired` attempts left
        // the window (the clock now sits at minute `cap`).
        long target = (expired - 1) * MINUTE + WINDOW_NANOS + 30_000L * MS;
        long current = (long) cap * MINUTE;
        h.clock.addAndGet(target - current);
        assertThat(h.login(extra, WRONG).kind()).isEqualTo(Kind.UNAUTHORIZED);

        Set<String> keys = storedKeys(h.throttle);
        assertThat(keys).hasSize(cap);
        assertThat(keys).doesNotContain(sha256(idents.get(0).mapKey()));
        assertThat(keys).contains(sha256(extra.mapKey()));
        for (int i = 1; i < cap; i++) {
            assertThat(keys).contains(sha256(idents.get(i).mapKey()));
        }
    }
}
