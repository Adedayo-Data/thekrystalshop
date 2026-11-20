package com.kiosq.common.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.kiosq.common.ratelimit.RateLimitService.Decision;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * Feature: 02-mvp-auth-catalog, Property 18: Rule matching and keys.
 *
 * <p><b>Validates: Requirements 16.2, 16.3, 16.4, 16.5, 16.6, 16.11, 16.12</b>
 *
 * <p>The clock is frozen, so a bucket never refills and capacity 1 means the second call denies.
 */
class RateLimitRuleMatchingPropertyTest {

    private static final List<String> METHODS = List.of("GET", "POST", "PUT", "PATCH", "DELETE");

    private static RateLimitService service(long auth, long recoverIp, long recoverOrder, long deliver, long webhook) {
        RateLimitProperties props = new RateLimitProperties();
        set(props.getAuth(), auth);
        set(props.getRecoverIp(), recoverIp);
        set(props.getRecoverOrder(), recoverOrder);
        set(props.getDeliver(), deliver);
        set(props.getWebhook(), webhook);
        BucketStore store = new BucketStore(100_000, Duration.ofHours(1), () -> 0L);
        return new RateLimitService(RateLimitService.defaultRules(props), store, () -> 0L);
    }

    private static void set(RateLimitProperties.Rule rule, long capacity) {
        rule.setCapacity(capacity);
        rule.setPeriod(Duration.ofHours(1));
    }

    private static RateLimitService tight() {
        return service(1, 1, 1, 1, 1);
    }

    @Provide
    Arbitrary<String> methods() {
        return Arbitraries.of(METHODS);
    }

    @Provide
    Arbitrary<String> ips() {
        return Combinators.combine(Arbitraries.integers().between(1, 254), Arbitraries.integers().between(0, 255),
                Arbitraries.integers().between(0, 255), Arbitraries.integers().between(1, 254))
                .as((a, b, c, d) -> a + "." + b + "." + c + "." + d);
    }

    @Provide
    Arbitrary<String> segment() {
        return Arbitraries.strings().withCharRange('a', 'z').withCharRange('0', '9').ofMinLength(1).ofMaxLength(12);
    }

    @Provide
    Arbitrary<String> uuids() {
        return Arbitraries.randomValue(r -> new UUID(r.nextLong(), r.nextLong()).toString());
    }

    /** Paths that match none of the four rules. */
    @Provide
    Arbitrary<String> unlimitedPaths() {
        Arbitrary<String> seg = segment();
        return Arbitraries.oneOf(
                Arbitraries.just("/api/v1/orders"),
                Arbitraries.just("/actuator/health"),
                Arbitraries.just("/api/v1/seller/products"),
                seg.map(s -> "/api/v1/products/" + s),
                seg.map(s -> "/api/v1/orders/" + s),
                seg.map(s -> "/api/v1/orders/" + s + "/pay"),
                seg.map(s -> "/api/v1/seller/orders/" + s),
                seg.map(s -> "/api/v1/admin/" + s),
                seg.map(s -> "/api/v1/authx/" + s),
                seg.map(s -> "/other/" + s));
    }

    @Property(tries = 100)
    void pathsOutsideTheRulesAreNeverLimited(@ForAll("methods") String method,
            @ForAll("unlimitedPaths") String path, @ForAll("ips") String ip) {
        RateLimitService svc = tight();
        for (int i = 0; i < 5; i++) {
            Decision d = svc.check(method, path, ip);
            assertThat(d.allowed()).isTrue();
            assertThat(d.ruleId()).isNull();
        }
        assertThat(svc.bucketCount()).isZero();
    }

    @Property(tries = 100)
    void authRuleAppliesToAnyMethodUnderAuthPath(@ForAll("methods") String method, @ForAll("segment") String a,
            @ForAll("segment") String b, @ForAll("ips") String ip) {
        RateLimitService svc = tight();
        // Different paths and methods under /api/v1/auth share one per-IP bucket.
        Decision first = svc.check(method, "/api/v1/auth/" + a, ip);
        Decision second = svc.check("POST", "/api/v1/auth/" + a + "/" + b, ip);
        assertThat(first.allowed()).isTrue();
        assertThat(first.ruleId()).isEqualTo("auth");
        assertThat(second.allowed()).isFalse();
        assertThat(second.ruleId()).isEqualTo("auth");
        assertThat(second.retryAfterSeconds()).isGreaterThanOrEqualTo(1);
    }

    @Property(tries = 100)
    void deliverAndWebhookRulesApplyToPostOnly(@ForAll("uuids") String id, @ForAll("ips") String ip) {
        RateLimitService svc = tight();
        String deliver = "/api/v1/seller/orders/" + id + "/deliver";
        String webhook = "/api/v1/webhooks/flutterwave";
        for (String method : List.of("GET", "PUT", "PATCH", "DELETE")) {
            assertThat(svc.check(method, deliver, ip).ruleId()).isNull();
            assertThat(svc.check(method, webhook, ip).ruleId()).isNull();
        }
        assertThat(svc.check("POST", deliver, ip)).matches(Decision::allowed).matches(d -> "deliver".equals(d.ruleId()));
        assertThat(svc.check("POST", deliver, ip).allowed()).isFalse();
        assertThat(svc.check("POST", webhook, ip)).matches(Decision::allowed).matches(d -> "webhook".equals(d.ruleId()));
        assertThat(svc.check("POST", webhook, ip).allowed()).isFalse();
    }

    @Property(tries = 100)
    void differentAddressesNeverShareAnIpBucket(@ForAll("ips") String ipA, @ForAll("ips") String ipB,
            @ForAll("uuids") String id, @ForAll("segment") String seg) {
        net.jqwik.api.Assume.that(!ipA.equals(ipB));
        RateLimitService svc = tight();
        List<String> paths = List.of("/api/v1/auth/" + seg, "/api/v1/seller/orders/" + id + "/deliver",
                "/api/v1/webhooks/flutterwave");
        for (String path : paths) {
            assertThat(svc.check("POST", path, ipA).allowed()).isTrue();
            assertThat(svc.check("POST", path, ipA).allowed()).isFalse();
            assertThat(svc.check("POST", path, ipB).allowed()).isTrue();
        }
    }

    @Property(tries = 100)
    void recoverConsumesIpTokenThenOrderTokenOnEveryAttempt(@ForAll("uuids") String id1,
            @ForAll("uuids") String id2, @ForAll("ips") String ip) {
        net.jqwik.api.Assume.that(!id1.equals(id2));
        // IP capacity 2, order capacity 100: the IP bucket alone ends it, whatever the order.
        RateLimitService ipBound = service(60, 2, 100, 60, 600);
        assertThat(ipBound.check("POST", "/api/v1/orders/" + id1 + "/recover-token", ip).allowed()).isTrue();
        assertThat(ipBound.check("POST", "/api/v1/orders/" + id2 + "/recover-token", ip).allowed()).isTrue();
        Decision denied = ipBound.check("POST", "/api/v1/orders/" + id1 + "/recover-token", ip);
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.ruleId()).isEqualTo("recover");

        // IP capacity 3, order capacity 1: the second try on one order is denied but still costs the IP.
        RateLimitService orderBound = service(60, 3, 1, 60, 600);
        String path = "/api/v1/orders/" + id1 + "/recover-token";
        assertThat(orderBound.check("POST", path, ip).allowed()).isTrue();
        assertThat(orderBound.check("POST", path, ip).allowed()).isFalse(); // IP token 2 spent
        assertThat(orderBound.check("POST", path, ip).allowed()).isFalse(); // IP token 3 spent
        // IP bucket is now empty, so another order is denied too.
        assertThat(orderBound.check("POST", "/api/v1/orders/" + id2 + "/recover-token", ip).allowed()).isFalse();
        // Recover is POST only.
        assertThat(orderBound.check("GET", path, ip).ruleId()).isNull();
    }

    @Property(tries = 100)
    void everySpellingOfOneOrderIdSharesOneOrderBucket(@ForAll("uuids") String id, @ForAll("ips") String ip) {
        // Order capacity 2 with plenty of IP capacity and a different IP per call.
        RateLimitService svc = service(60, 1000, 2, 60, 600);
        String lower = id.toLowerCase();
        String upper = id.toUpperCase();
        assertThat(svc.check("POST", "/api/v1/orders/" + lower + "/recover-token", ip + "1").allowed()).isTrue();
        assertThat(svc.check("POST", "/api/v1/orders/" + upper + "/recover-token", ip + "2").allowed()).isTrue();
        assertThat(svc.check("POST", "/api/v1/orders/" + lower + "/recover-token", ip + "3").allowed()).isFalse();
        assertThat(svc.check("POST", "/api/v1/orders/" + upper + "/recover-token", ip + "4").allowed()).isFalse();
    }

    @Property(tries = 50)
    void shortFormUuidSharesTheBucketOfItsCanonicalForm(@ForAll("ips") String ip) {
        RateLimitService svc = service(60, 1000, 2, 60, 600);
        String canonical = "00000000-0000-0000-0000-000000000001";
        assertThat(svc.check("POST", "/api/v1/orders/0-0-0-0-1/recover-token", ip + "1").allowed()).isTrue();
        assertThat(svc.check("POST", "/api/v1/orders/" + canonical + "/recover-token", ip + "2").allowed()).isTrue();
        assertThat(svc.check("POST", "/api/v1/orders/0-0-0-0-1/recover-token", ip + "3").allowed()).isFalse();
    }

    @Property(tries = 100)
    void unknownOrdersAreLimitedLikeExistingOnes(@ForAll("segment") String junk, @ForAll("ips") String ip) {
        RateLimitService svc = service(60, 1000, 1, 60, 600);
        String path = "/api/v1/orders/" + junk + "/recover-token";
        assertThat(svc.check("POST", path, ip + "1")).matches(Decision::allowed).matches(d -> "recover".equals(d.ruleId()));
        assertThat(svc.check("POST", path.toUpperCase().replace("/API/V1/ORDERS/", "/api/v1/orders/")
                .replace("/RECOVER-TOKEN", "/recover-token"), ip + "2").allowed()).isFalse();
    }

    @Property(tries = 100)
    void forwardedForHeaderNeverChangesTheKey(@ForAll("ips") String remote, @ForAll("ips") String spoof) {
        MockHttpServletRequest plain = new MockHttpServletRequest();
        plain.setRemoteAddr(remote);
        MockHttpServletRequest spoofed = new MockHttpServletRequest();
        spoofed.setRemoteAddr(remote);
        spoofed.addHeader("X-Forwarded-For", spoof);
        spoofed.addHeader("Forwarded", "for=" + spoof);
        assertThat(ClientIp.of(spoofed)).isEqualTo(remote).isEqualTo(ClientIp.of(plain));

        RateLimitService svc = tight();
        assertThat(svc.check("POST", "/api/v1/auth/login", ClientIp.of(plain)).allowed()).isTrue();
        assertThat(svc.check("POST", "/api/v1/auth/login", ClientIp.of(spoofed)).allowed()).isFalse();
    }
}
