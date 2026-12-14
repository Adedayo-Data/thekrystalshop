package com.kiosq.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.kiosq.auth.service.JwtIssuer;
import com.kiosq.common.ratelimit.RateLimitProperties;
import com.kiosq.product.service.CloudinaryProperties;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * Cloudinary, rate-limit and JWT TTL settings fail startup in every profile, name the setting and
 * never echo the value. No Docker needed.
 * **Validates: Requirements 6.9, 16.7, 16.13, 16.18**
 */
class AuthCatalogStartupValidationTest {

    @Configuration
    @EnableConfigurationProperties({CloudinaryProperties.class, RateLimitProperties.class})
    @Import(JwtIssuer.class)
    static class Config {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }

    private static final String SECRET = "0123456789abcdef0123456789abcdef0123456789abcdef";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Config.class)
            .withPropertyValues("kiosq.cloudinary.cloud-name=kiosq-test",
                    "kiosq.security.jwt-secret=" + SECRET,
                    "kiosq.security.jwt-seller-ttl=PT24H",
                    "kiosq.security.jwt-admin-ttl=PT8H");

    @Test
    void badJwtTtlsFailNamingTheVariableAndNeverEchoTheValue() {
        String[][] cases = {
                {"kiosq.security.jwt-seller-ttl", "JWT_SELLER_TTL"},
                {"kiosq.security.jwt-admin-ttl", "JWT_ADMIN_TTL"}};
        for (String[] c : cases) {
            for (String bad : new String[] {"PT0S", "-PT1H", "PT-1H", "24hours", "86400"}) {
                runner.withPropertyValues(c[0] + "=" + bad).run(ctx -> {
                    assertThat(ctx).hasFailed();
                    assertThat(ctx).getFailure().rootCause().hasMessageContaining(c[1])
                            .hasMessageNotContaining(bad);
                });
            }
        }
    }

    @Test
    void defaultsAndValidCloudNameStart() {
        runner.run(ctx -> assertThat(ctx).hasNotFailed());
    }

    @Test
    void missingCloudNameFailsNamingTheVariable() {
        new ApplicationContextRunner().withUserConfiguration(Config.class)
                .withPropertyValues("kiosq.security.jwt-secret=" + SECRET,
                        "kiosq.security.jwt-seller-ttl=PT24H", "kiosq.security.jwt-admin-ttl=PT8H")
                .run(ctx -> assertThat(ctx).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("CLOUDINARY_CLOUD_NAME"));
    }

    @Test
    void blankCloudNameFailsNamingTheVariable() {
        runner.withPropertyValues("kiosq.cloudinary.cloud-name=   ")
                .run(ctx -> assertThat(ctx).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("CLOUDINARY_CLOUD_NAME"));
    }

    @Test
    void invalidCloudNamesFailAndNeverEchoTheValue() {
        for (String bad : new String[] {"bad/name", "has space", "dot.name", "a%2Fb", "x?y"}) {
            runner.withPropertyValues("kiosq.cloudinary.cloud-name=" + bad).run(ctx -> {
                assertThat(ctx).hasFailed();
                assertThat(ctx.getStartupFailure().getMessage()).doesNotContain(bad);
                assertThat(ctx.getStartupFailure().getCause() == null
                        ? ctx.getStartupFailure().getMessage()
                        : String.valueOf(ctx.getStartupFailure().getCause().getMessage()))
                        .doesNotContain(bad);
                assertThat(ctx).getFailure().rootCause().hasMessageContaining("CLOUDINARY_CLOUD_NAME")
                        .hasMessageNotContaining(bad);
            });
        }
    }

    @Test
    void nonPositiveCapacityAndPeriodFailNamingTheProperty() {
        String[] rules = {"auth", "recover-ip", "recover-order", "deliver", "webhook"};
        for (String rule : rules) {
            String prefix = "kiosq.ratelimit." + rule;
            for (String bad : new String[] {"0", "-5"}) {
                runner.withPropertyValues(prefix + ".capacity=" + bad)
                        .run(ctx -> assertThat(ctx).hasFailed().getFailure().rootCause()
                                .hasMessageContaining(prefix + ".capacity"));
            }
            for (String bad : new String[] {"0s", "-1m"}) {
                runner.withPropertyValues(prefix + ".period=" + bad)
                        .run(ctx -> assertThat(ctx).hasFailed().getFailure().rootCause()
                                .hasMessageContaining(prefix + ".period"));
            }
        }
    }

    @Test
    void nonPositiveLoginFailureAndBucketSettingsFailNamingTheProperty() {
        runner.withPropertyValues("kiosq.ratelimit.login-failures.max=0")
                .run(ctx -> assertThat(ctx).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("kiosq.ratelimit.login-failures.max"));
        runner.withPropertyValues("kiosq.ratelimit.login-failures.window=0s")
                .run(ctx -> assertThat(ctx).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("kiosq.ratelimit.login-failures.window"));
        runner.withPropertyValues("kiosq.ratelimit.max-buckets=-1")
                .run(ctx -> assertThat(ctx).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("kiosq.ratelimit.max-buckets"));
        runner.withPropertyValues("kiosq.ratelimit.idle-eviction=0s")
                .run(ctx -> assertThat(ctx).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("kiosq.ratelimit.idle-eviction"));
    }

    @Test
    void capacityTimesPeriodOverflowFails() {
        runner.withPropertyValues("kiosq.ratelimit.auth.capacity=9223372036854775807",
                        "kiosq.ratelimit.auth.period=2s", "kiosq.ratelimit.idle-eviction=1h")
                .run(ctx -> assertThat(ctx).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("kiosq.ratelimit.auth"));
    }

    @Test
    void idleEvictionShorterThanLongestPeriodOrLoginWindowFails() {
        runner.withPropertyValues("kiosq.ratelimit.idle-eviction=30m")
                .run(ctx -> assertThat(ctx).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("kiosq.ratelimit.idle-eviction"));
        // Every rule period is set below the 10 minute idle eviction, so only the 15 minute login window can fail.
        runner.withPropertyValues("kiosq.ratelimit.recover-ip.period=1m", "kiosq.ratelimit.otp-request.period=1m",
                        "kiosq.ratelimit.recover-order.period=1m", "kiosq.ratelimit.contact.period=1m",
                        "kiosq.ratelimit.idle-eviction=10m")
                .run(ctx -> assertThat(ctx).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("login-failures.window"));
    }
}
