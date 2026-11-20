package com.kiosq.auth.service;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.kiosq.support.AbstractPostgresIT;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;

/** Validates: Requirements 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7, 14.5 */
class InitialAdminSeederIT extends AbstractPostgresIT {

    private static final String PASSWORD = "S3cret-Passw0rd!";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private TransactionTemplate tx;
    @Autowired
    private PasswordEncoder encoder;

    private Logger seederLogger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void attachAppender() {
        seederLogger = (Logger) LoggerFactory.getLogger(InitialAdminSeeder.class);
        appender = new ListAppender<>();
        appender.start();
        seederLogger.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        seederLogger.detachAppender(appender);
        appender.stop();
    }

    private InitialAdminSeeder seeder(String email, String password) {
        return new InitialAdminSeeder(email, password, jdbc, tx, encoder);
    }

    private void run(InitialAdminSeeder seeder) {
        seeder.run(new DefaultApplicationArguments());
    }

    private int adminCount() {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM admins", Integer.class);
        return n == null ? 0 : n;
    }

    private long logCount(Level level) {
        return appender.list.stream().filter(e -> e.getLevel() == level).count();
    }

    @Test
    void seedsWhenTableIsEmpty() {
        run(seeder("  Founder@Example.COM ", PASSWORD));

        assertThat(adminCount()).isEqualTo(1);
        String email = jdbc.queryForObject("SELECT email FROM admins", String.class);
        String hash = jdbc.queryForObject("SELECT password_hash FROM admins", String.class);
        assertThat(email).isEqualTo("founder@example.com");
        assertThat(hash).isNotEqualTo(PASSWORD);
        assertThat(encoder.matches(PASSWORD, hash)).isTrue();
        assertThat(logCount(Level.WARN)).isZero();
    }

    @Test
    void skipsWithoutWarningWhenAnAdminExists() {
        run(seeder("first@example.com", PASSWORD));
        appender.list.clear();

        run(seeder("second@example.com", PASSWORD));

        assertThat(adminCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT email FROM admins", String.class)).isEqualTo("first@example.com");
        assertThat(logCount(Level.WARN)).isZero();
    }

    @Test
    void skipsWhenBothUnset() {
        run(seeder("", ""));
        run(seeder(null, "   "));

        assertThat(adminCount()).isZero();
        assertThat(logCount(Level.WARN)).isZero();
    }

    @Test
    void warnsWhenOnlyOneIsSet() {
        run(seeder("only@example.com", ""));
        run(seeder("", PASSWORD));

        assertThat(adminCount()).isZero();
        assertThat(logCount(Level.WARN)).isEqualTo(2);
        assertThat(appender.list.get(0).getFormattedMessage()).contains(InitialAdminSeedPlan.PASSWORD_VARIABLE);
        assertThat(appender.list.get(1).getFormattedMessage()).contains(InitialAdminSeedPlan.EMAIL_VARIABLE);
    }

    @Test
    void warnsWhenValuesAreInvalid() {
        run(seeder("not-an-email", "short"));

        assertThat(adminCount()).isZero();
        assertThat(logCount(Level.WARN)).isEqualTo(1);
        String message = appender.list.get(0).getFormattedMessage();
        assertThat(message).contains(InitialAdminSeedPlan.EMAIL_VARIABLE, InitialAdminSeedPlan.PASSWORD_VARIABLE);
        assertThat(message).doesNotContain("not-an-email").doesNotContain("short");
    }

    @Test
    void twoSeedersOnTwoThreadsLeaveOneRow() throws Exception {
        assertConcurrentSeedLeavesOneRow("same@example.com", "same@example.com");
    }

    @Test
    void twoSeedersWithDifferentEmailsLeaveOneRow() throws Exception {
        assertConcurrentSeedLeavesOneRow("alpha@example.com", "beta@example.com");
    }

    private void assertConcurrentSeedLeavesOneRow(String emailA, String emailB) throws Exception {
        InitialAdminSeeder a = seeder(emailA, PASSWORD);
        InitialAdminSeeder b = seeder(emailB, PASSWORD);
        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (InitialAdminSeeder s : List.of(a, b)) {
                futures.add(pool.submit(() -> {
                    barrier.await();
                    run(s);
                    return null;
                }));
            }
            for (Future<?> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(adminCount()).isEqualTo(1);
        assertThat(logCount(Level.WARN)).isZero();
    }

    @Test
    void logsNeverContainPasswordOrHash() {
        run(seeder("logs@example.com", PASSWORD));
        run(seeder("again@example.com", PASSWORD));
        run(seeder("bad", PASSWORD));
        run(seeder("", PASSWORD));
        run(seeder("", ""));
        String hash = jdbc.queryForObject("SELECT password_hash FROM admins", String.class);

        assertThat(appender.list).isNotEmpty();
        for (ILoggingEvent event : appender.list) {
            String text = event.getFormattedMessage() + " " + event.getMessage()
                    + " " + (event.getThrowableProxy() == null ? "" : event.getThrowableProxy().getMessage());
            assertThat(text).doesNotContain(PASSWORD).doesNotContain(hash);
            assertThat(text).doesNotContain("$2a$").doesNotContain("$2b$");
        }
    }
}
