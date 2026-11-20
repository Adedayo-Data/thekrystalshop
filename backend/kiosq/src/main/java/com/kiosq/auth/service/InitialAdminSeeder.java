package com.kiosq.auth.service;

import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Creates the first admin from INITIAL_ADMIN_EMAIL and INITIAL_ADMIN_PASSWORD when the admins table is empty.
 * Log lines name variables only and never include the password or its hash.
 */
@Component
public class InitialAdminSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(InitialAdminSeeder.class);

    /** Arbitrary constant key for the transaction-scoped advisory lock. */
    static final long SEED_LOCK_KEY = 7_302_024_001L;

    private enum Result { SKIPPED, SEEDED }

    private final String email;
    private final String password;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final PasswordEncoder encoder;

    public InitialAdminSeeder(@Value("${kiosq.admin.initial-email:}") String email,
                              @Value("${kiosq.admin.initial-password:}") String password,
                              JdbcTemplate jdbc, TransactionTemplate tx, PasswordEncoder encoder) {
        this.email = email;
        this.password = password;
        this.jdbc = jdbc;
        this.tx = tx;
        this.encoder = encoder;
    }

    @Override
    public void run(ApplicationArguments args) {
        InitialAdminSeedPlan.Decision decision = InitialAdminSeedPlan.decide(email, password);
        switch (decision.action()) {
            case SKIP_UNSET -> {
                log.info("No initial admin seeded: {} and {} are not set.",
                        InitialAdminSeedPlan.EMAIL_VARIABLE, InitialAdminSeedPlan.PASSWORD_VARIABLE);
                return;
            }
            case WARN_PARTIAL -> {
                log.warn("No initial admin seeded: {} is missing while the other variable is set.",
                        decision.variableNames().get(0));
                return;
            }
            case WARN_INVALID -> {
                log.warn("No initial admin seeded: invalid value in {}.", String.join(", ", decision.variableNames()));
                return;
            }
            case SEED -> { /* continue below */ }
        }

        String normalisedEmail = email.strip().toLowerCase(Locale.ROOT);
        try {
            Result result = tx.execute(status -> {
                jdbc.queryForList("SELECT pg_advisory_xact_lock(?)", SEED_LOCK_KEY);
                Integer admins = jdbc.queryForObject("SELECT count(*) FROM admins", Integer.class);
                if (admins != null && admins > 0) {
                    return Result.SKIPPED;
                }
                int inserted = jdbc.update(
                        "INSERT INTO admins (id, email, password_hash) VALUES (?, ?, ?) "
                                + "ON CONFLICT (email) DO NOTHING",
                        UUID.randomUUID(), normalisedEmail, encoder.encode(password));
                return inserted > 0 ? Result.SEEDED : Result.SKIPPED;
            });
            if (result == Result.SEEDED) {
                log.info("Initial admin was seeded.");
            }
        } catch (DataAccessException e) {
            log.warn("Initial admin seeding failed because of a database error; startup continues.");
        }
    }
}
