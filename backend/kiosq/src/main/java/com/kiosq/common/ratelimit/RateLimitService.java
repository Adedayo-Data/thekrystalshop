package com.kiosq.common.ratelimit;

import com.kiosq.common.ratelimit.BucketStore.Admission;
import com.kiosq.common.ratelimit.RateLimitRule.Limit;
import com.kiosq.common.ratelimit.RateLimitRule.Scope;
import com.kiosq.common.ratelimit.RateLimitRule.ScopedLimit;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.PathContainer.Options;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * Decides whether a request may proceed. Free of servlet types so it can be tested directly.
 * A request matches at most one rule. All scopes of that rule are consumed in order, and a token
 * taken by an earlier scope is not given back when a later scope denies.
 */
@Service
public class RateLimitService {

    private static final Logger log = LoggerFactory.getLogger(RateLimitService.class);
    private static final long WARN_INTERVAL_NANOS = Duration.ofMinutes(1).toNanos();
    private static final int MAX_RAW_KEY_LENGTH = 64;

    public record Decision(boolean allowed, long retryAfterSeconds, String ruleId) {

        static final Decision ALLOWED = new Decision(true, 0, null);

        static Decision allowed(String ruleId) {
            return new Decision(true, 0, ruleId);
        }

        static Decision denied(long retryAfterSeconds, String ruleId) {
            return new Decision(false, Math.max(1, retryAfterSeconds), ruleId);
        }
    }

    private record CompiledRule(RateLimitRule rule, PathPattern pattern) {}

    private final List<CompiledRule> rules;
    private final BucketStore buckets;
    private final LongSupplier nanoClock;
    private final ConcurrentHashMap<String, Long> lastWarn = new ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    public RateLimitService(RateLimitProperties props) {
        this(defaultRules(props), new BucketStore(props.getMaxBuckets(), props.getIdleEviction(), System::nanoTime),
                System::nanoTime);
    }

    /** For tests: explicit rules, store and clock. */
    RateLimitService(List<RateLimitRule> rules, BucketStore buckets, LongSupplier nanoClock) {
        PathPatternParser parser = new PathPatternParser();
        parser.setMatchOptionalTrailingSeparator(true);
        this.rules = rules.stream().map(r -> new CompiledRule(r, parser.parse(r.pathPattern()))).toList();
        this.buckets = buckets;
        this.nanoClock = nanoClock;
    }

    static List<RateLimitRule> defaultRules(RateLimitProperties props) {
        // The first matching rule wins, so the narrower login-code rule must come before the general auth rule.
        return List.of(
                new RateLimitRule("otp-request", "POST", "/api/v1/auth/otp/request",
                        List.of(scoped(Scope.CLIENT_IP, props.getOtpRequest()))),
                new RateLimitRule("auth", null, "/api/v1/auth/**",
                        List.of(scoped(Scope.CLIENT_IP, props.getAuth()))),
                new RateLimitRule("recover", "POST", "/api/v1/orders/{id}/recover-token",
                        List.of(scoped(Scope.CLIENT_IP, props.getRecoverIp()),
                                scoped(Scope.ORDER_ID, props.getRecoverOrder()))),
                new RateLimitRule("deliver", "POST", "/api/v1/seller/orders/{id}/deliver",
                        List.of(scoped(Scope.CLIENT_IP, props.getDeliver()))),
                new RateLimitRule("webhook", "POST", "/api/v1/webhooks/flutterwave",
                        List.of(scoped(Scope.CLIENT_IP, props.getWebhook()))),
                new RateLimitRule("events", "POST", "/api/v1/products/{id}/events",
                        List.of(scoped(Scope.CLIENT_IP, props.getEvents()))),
                new RateLimitRule("contact", "POST", "/api/v1/contact",
                        List.of(scoped(Scope.CLIENT_IP, props.getContact()))));
    }

    private static ScopedLimit scoped(Scope scope, RateLimitProperties.Rule rule) {
        return new ScopedLimit(scope, new Limit(Math.toIntExact(rule.getCapacity()), rule.getPeriod()));
    }

    public Decision check(String method, String path, String clientIp) {
        if (path == null) {
            return Decision.ALLOWED;
        }
        PathContainer container = PathContainer.parsePath(path, Options.HTTP_PATH);
        for (CompiledRule compiled : rules) {
            RateLimitRule rule = compiled.rule();
            if (rule.method() != null && !rule.method().equalsIgnoreCase(method)) {
                continue;
            }
            PathPattern.PathMatchInfo match = compiled.pattern().matchAndExtract(container);
            if (match == null) {
                continue;
            }
            return consume(rule, match.getUriVariables().get("id"), clientIp);
        }
        return Decision.ALLOWED;
    }

    private Decision consume(RateLimitRule rule, String orderIdSegment, String clientIp) {
        String ip = clientIp == null ? "unknown" : clientIp;
        for (ScopedLimit scoped : rule.scopes()) {
            String subject = scoped.scope() == Scope.ORDER_ID ? canonicalOrderKey(orderIdSegment) : ip;
            String key = rule.id() + ":" + scoped.scope().name().toLowerCase(Locale.ROOT) + ":" + subject;
            Admission admission = buckets.tryConsume(key, scoped.limit());
            if (!admission.admitted()) {
                warnThrottled(rule.id(), ip);
                long wait = admission.status() == BucketStore.Status.STORE_FULL ? 1 : admission.retryAfterSeconds();
                return Decision.denied(wait, rule.id());
            }
        }
        return Decision.allowed(rule.id());
    }

    /** Canonical lowercase UUID when the segment parses, otherwise the lowercased segment cut to 64 characters. */
    static String canonicalOrderKey(String segment) {
        String raw = segment == null ? "" : segment;
        try {
            return UUID.fromString(raw).toString();
        } catch (IllegalArgumentException e) {
            String lower = raw.toLowerCase(Locale.ROOT);
            return lower.length() > MAX_RAW_KEY_LENGTH ? lower.substring(0, MAX_RAW_KEY_LENGTH) : lower;
        }
    }

    /** At most one WARN per rule per minute. Logs the rule id and a hashed IP prefix only. */
    private void warnThrottled(String ruleId, String ip) {
        long now = nanoClock.getAsLong();
        boolean[] emit = {false};
        lastWarn.compute(ruleId, (k, last) -> {
            if (last == null || now - last >= WARN_INTERVAL_NANOS) {
                emit[0] = true;
                return now;
            }
            return last;
        });
        if (emit[0]) {
            log.warn("Rate limit hit: rule={} ip={}", ruleId, ClientIp.hashPrefix(ip));
        }
    }

    @Scheduled(fixedDelay = 10 * 60 * 1000L, initialDelay = 10 * 60 * 1000L)
    public void evictExpired() {
        buckets.evictExpired();
    }

    int bucketCount() {
        return buckets.size();
    }
}
