package com.kiosq.support;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.Base64;
import java.util.List;
import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * Base class for integration tests against a real PostgreSQL (Testcontainers).
 *
 * <ul>
 *   <li>One container is shared by every subclass in the JVM (started once, stopped by Ryuk).</li>
 *   <li>Flyway runs the real migrations when the Spring context starts.</li>
 *   <li>A fixed test {@code PIN_ENCRYPTION_KEY} (32 bytes, base64) is set.</li>
 *   <li>A {@link MutableClock} replaces the production {@link Clock}; it is reset before each test.</li>
 *   <li>{@link #truncateAllData()} empties all tables between tests, bypassing the append-only triggers.</li>
 * </ul>
 *
 * Stub beans for the Flutterwave client and the notifier are added to
 * {@link TestSupportConfig} by tasks 6.1 and 8.1, once those interfaces exist.
 */
@SpringBootTest
@Import(AbstractPostgresIT.TestSupportConfig.class)
// Very high limits so ordinary ITs never hit them. Kept under the capacity * period overflow
// cap in RateLimitProperties. A subclass can lower them with its own @TestPropertySource.
@TestPropertySource(properties = {
        "kiosq.ratelimit.auth.capacity=1000000",
        "kiosq.ratelimit.otp-request.capacity=1000000",
        "kiosq.ratelimit.recover-ip.capacity=1000000",
        "kiosq.ratelimit.recover-order.capacity=1000000",
        "kiosq.ratelimit.deliver.capacity=1000000",
        "kiosq.ratelimit.webhook.capacity=1000000",
        "kiosq.ratelimit.login-failures.max=100000"
})
public abstract class AbstractPostgresIT {

    /** 32 bytes of 0x01..0x20, base64 encoded. Test use only. */
    public static final String TEST_PIN_ENCRYPTION_KEY = Base64.getEncoder().encodeToString(testKeyBytes());

    /** 32 bytes of 0x02, base64 encoded. Test use only. */
    public static final String TEST_OTP_HMAC_KEY = "AgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI=";

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", SharedPostgres::jdbcUrl);
        registry.add("spring.datasource.username", SharedPostgres::username);
        registry.add("spring.datasource.password", SharedPostgres::password);
        registry.add("kiosq.cloudinary.cloud-name", () -> "kiosq-test");
        registry.add("kiosq.security.pin-encryption-key", () -> TEST_PIN_ENCRYPTION_KEY);
        registry.add("kiosq.security.otp-hmac-key", () -> TEST_OTP_HMAC_KEY);
        registry.add("kiosq.security.jwt-secret",
                () -> "test-jwt-secret-test-jwt-secret-test-jwt-secret-1234567890");
        registry.add("kiosq.security.frontend-origin", () -> "http://localhost:5173");
        registry.add("kiosq.flutterwave.secret-key", () -> "test-flw-secret-key");
        registry.add("kiosq.flutterwave.webhook-secret-hash", () -> "test-webhook-hash");
    }

    @Autowired
    protected DataSource dataSource;

    @Autowired
    protected MutableClock clock;

    @BeforeEach
    void resetClockBeforeTest() {
        clock.reset();
    }

    @AfterEach
    void cleanDatabaseAfterTest() throws SQLException {
        truncateAllData();
    }

    /**
     * Removes all rows from every application table and restarts identities.
     * Uses {@code session_replication_role = replica} on a dedicated connection so the
     * append-only triggers on {@code ledger_entries} and {@code audit_entries} (including the
     * TRUNCATE guards) do not fire. The setting is local to that connection and is reset
     * before the connection returns to the pool. Test code only; the container user is a superuser.
     */
    protected void truncateAllData() throws SQLException {
        // Child tables first is not required with CASCADE, but the full list keeps intent clear.
        List<String> tables = List.of(
                "audit_entries", "ledger_entries", "disputes", "orders", "products", "sellers", "admins",
                "login_codes", "refresh_tokens");
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            boolean previousAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(true);
            try {
                statement.execute("SET session_replication_role = replica");
                statement.execute("TRUNCATE TABLE " + String.join(", ", tables) + " RESTART IDENTITY CASCADE");
            } finally {
                statement.execute("SET session_replication_role = DEFAULT");
                connection.setAutoCommit(previousAutoCommit);
            }
        }
    }

    private static byte[] testKeyBytes() {
        byte[] key = new byte[32];
        for (int i = 0; i < key.length; i++) {
            key[i] = (byte) (i + 1);
        }
        return key;
    }

    /** Test-side beans shared by all integration tests. */
    @TestConfiguration(proxyBeanMethods = false)
    public static class TestSupportConfig {

        @Bean
        @Primary
        public MutableClock mutableClock() {
            return new MutableClock();
        }

        /** Keeps the emailed codes in memory so tests can read them instead of sending mail. */
        @Bean
        @Primary
        public CapturingLoginCodeSender capturingLoginCodeSender() {
            return new CapturingLoginCodeSender();
        }
    }
}
