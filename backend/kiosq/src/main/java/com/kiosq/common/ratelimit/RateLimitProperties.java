package com.kiosq.common.ratelimit;

import java.time.Duration;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

/**
 * Settings from {@code kiosq.ratelimit.*}. Every check runs in every profile and a failure
 * names the property, for example {@code kiosq.ratelimit.auth.capacity must be positive}.
 */
@Component
@Validated
@ConfigurationProperties(prefix = "kiosq.ratelimit")
public class RateLimitProperties implements InitializingBean {

    private final Rule auth = new Rule(60, Duration.ofMinutes(1));
    // Emailed login codes: every request sends an email, so this is limited per IP.
    private final Rule otpRequest = new Rule(20, Duration.ofHours(1));
    private final Rule recoverIp = new Rule(20, Duration.ofHours(1));
    private final Rule recoverOrder = new Rule(5, Duration.ofHours(1));
    private final Rule deliver = new Rule(60, Duration.ofMinutes(1));
    private final Rule webhook = new Rule(600, Duration.ofMinutes(1));
    // Many visitors share one carrier IP, so this is generous. It only stops loops.
    private final Rule events = new Rule(300, Duration.ofMinutes(1));
    // The contact form sends an email each time, so it is limited per IP.
    private final Rule contact = new Rule(10, Duration.ofHours(1));
    private final LoginFailures loginFailures = new LoginFailures();
    private int maxBuckets = 10_000;
    private Duration idleEviction = Duration.ofHours(1);

    @Override
    public void afterPropertiesSet() {
        validate();
    }

    /** Throws {@link IllegalStateException} naming the first invalid property. */
    public void validate() {
        Duration longest = Duration.ZERO;
        longest = checkRule("auth", auth, longest);
        longest = checkRule("otp-request", otpRequest, longest);
        longest = checkRule("recover-ip", recoverIp, longest);
        longest = checkRule("recover-order", recoverOrder, longest);
        longest = checkRule("deliver", deliver, longest);
        longest = checkRule("webhook", webhook, longest);
        longest = checkRule("events", events, longest);
        longest = checkRule("contact", contact, longest);

        if (loginFailures.max <= 0) {
            throw fail("kiosq.ratelimit.login-failures.max must be positive");
        }
        if (!isPositive(loginFailures.window)) {
            throw fail("kiosq.ratelimit.login-failures.window must be positive");
        }
        if (maxBuckets <= 0) {
            throw fail("kiosq.ratelimit.max-buckets must be positive");
        }
        if (!isPositive(idleEviction)) {
            throw fail("kiosq.ratelimit.idle-eviction must be positive");
        }
        if (idleEviction.compareTo(longest) < 0) {
            throw fail("kiosq.ratelimit.idle-eviction must be at least the longest rule period");
        }
        if (idleEviction.compareTo(loginFailures.window) < 0) {
            throw fail("kiosq.ratelimit.idle-eviction must be at least kiosq.ratelimit.login-failures.window");
        }
    }

    private static Duration checkRule(String name, Rule rule, Duration longest) {
        String prefix = "kiosq.ratelimit." + name;
        if (rule.capacity <= 0) {
            throw fail(prefix + ".capacity must be positive");
        }
        if (!isPositive(rule.period)) {
            throw fail(prefix + ".period must be positive");
        }
        long periodNanos;
        try {
            periodNanos = rule.period.toNanos();
            Math.multiplyExact(rule.capacity, periodNanos);
        } catch (ArithmeticException e) {
            throw fail(prefix + ".capacity times " + prefix + ".period is too large");
        }
        return rule.period.compareTo(longest) > 0 ? rule.period : longest;
    }

    private static boolean isPositive(Duration d) {
        return d != null && !d.isNegative() && !d.isZero();
    }

    private static IllegalStateException fail(String message) {
        return new IllegalStateException(message);
    }

    public Rule getAuth() {
        return auth;
    }

    public Rule getOtpRequest() {
        return otpRequest;
    }

    public Rule getRecoverIp() {
        return recoverIp;
    }

    public Rule getRecoverOrder() {
        return recoverOrder;
    }

    public Rule getDeliver() {
        return deliver;
    }

    public Rule getWebhook() {
        return webhook;
    }

    public Rule getEvents() {
        return events;
    }

    public Rule getContact() {
        return contact;
    }

    public LoginFailures getLoginFailures() {
        return loginFailures;
    }

    public int getMaxBuckets() {
        return maxBuckets;
    }

    public void setMaxBuckets(int maxBuckets) {
        this.maxBuckets = maxBuckets;
    }

    public Duration getIdleEviction() {
        return idleEviction;
    }

    public void setIdleEviction(Duration idleEviction) {
        this.idleEviction = idleEviction;
    }

    /** One token-bucket rule: {@code capacity} tokens refilled over {@code period}. */
    public static class Rule {
        private long capacity;
        private Duration period;

        public Rule() {
        }

        Rule(long capacity, Duration period) {
            this.capacity = capacity;
            this.period = period;
        }

        public long getCapacity() {
            return capacity;
        }

        public void setCapacity(long capacity) {
            this.capacity = capacity;
        }

        public Duration getPeriod() {
            return period;
        }

        public void setPeriod(Duration period) {
            this.period = period;
        }
    }

    /** Failed-login throttle: {@code max} attempts per {@code window}. */
    public static class LoginFailures {
        private int max = 10;
        private Duration window = Duration.ofMinutes(15);

        public int getMax() {
            return max;
        }

        public void setMax(int max) {
            this.max = max;
        }

        public Duration getWindow() {
            return window;
        }

        public void setWindow(Duration window) {
            this.window = window;
        }
    }
}
