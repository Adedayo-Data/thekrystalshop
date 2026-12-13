package com.kiosq.release.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.kiosq.notify.StubNotifier;
import com.kiosq.support.AbstractPostgresIT;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/**
 * Release job against a real PostgreSQL, with a controllable clock.
 *
 * <p>Covers: startup catch-up on {@code ApplicationReadyEvent}, confirmation requests then release after the
 * maximum, failed notifier attempts counting, one failing order not stopping the others, and orders that must be
 * left alone (DISPUTED, window still open).
 *
 * <p><b>Validates: Requirements 11.1, 11.2, 11.3, 11.4, 11.8, 11.11, 11.12, 10.10</b>
 */
// These tests cover the "ask the buyer to confirm, then release" path, so they pin three requests.
// Production beta runs with 0 requests (release as soon as the window ends): see ReleaseJobZeroRequestsIT.
@TestPropertySource(properties = "kiosq.release.max-confirmation-requests=3")
class ReleaseJobIT extends AbstractPostgresIT {

    private static final Duration INTERVAL = Duration.ofHours(6);

    @Autowired
    private ReleaseJob releaseJob;

    @Autowired
    private ReleaseProperties releaseProperties;

    @Autowired
    private StubNotifier notifier;

    @Autowired
    private ConfigurableApplicationContext context;

    private JdbcTemplate jdbc;
    private UUID sellerId;
    private UUID productId;
    private Instant base;

    @BeforeEach
    void setUp() throws Exception {
        notifier.reset();
        jdbc = new JdbcTemplate(dataSource);
        base = clock.instant();
        sellerId = UUID.randomUUID();
        productId = UUID.randomUUID();
        jdbc.update("INSERT INTO sellers (id, email, password_hash, display_name) VALUES (?, ?, ?, ?)",
                sellerId, "seller-" + sellerId + "@example.com", "x".repeat(60), "Seller");
        jdbc.update("INSERT INTO products (id, seller_id, name, asking_price_kobo, floor_price_kobo) "
                + "VALUES (?, ?, 'Bag', 1000000, 800000)", productId, sellerId);
    }

    private void publishApplicationReady() {
        context.publishEvent(new ApplicationReadyEvent(new SpringApplication(), new String[0], context,
                Duration.ZERO));
    }

    private UUID insertDelivered(String state, Instant deadline) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO orders (id, product_id, seller_id, state, item_price_kobo, buyer_fee_kobo, "
                        + "seller_fee_kobo, total_kobo, buyer_name, buyer_phone, delivery_address, "
                        + "access_token_hash, payment_reference, created_at, expires_at, paid_at, delivered_at, "
                        + "inspection_deadline) "
                        + "VALUES (?, ?, ?, ?, 1000000, 0, 0, 1000000, 'Buyer', '08000000000', 'Lagos', ?, ?, "
                        + "?, ?, ?, ?, ?)",
                id, productId, sellerId, state, "a".repeat(64), "ref-" + id,
                Timestamp.from(base), Timestamp.from(base.plusSeconds(1800)), Timestamp.from(base),
                Timestamp.from(deadline.minus(Duration.ofHours(24))), Timestamp.from(deadline));
        return id;
    }

    private String stateOf(UUID id) {
        return jdbc.queryForObject("SELECT state FROM orders WHERE id = ?", String.class, id);
    }

    private int requestCountOf(UUID id) {
        return jdbc.queryForObject("SELECT confirm_request_count FROM orders WHERE id = ?", Integer.class, id);
    }

    private int auditCount(UUID id, String action) {
        return jdbc.queryForObject("SELECT count(*) FROM audit_entries WHERE order_id = ? AND action = ?",
                Integer.class, id, action);
    }

    @Test
    void startupRunRequestsConfirmationThenReleasesAfterTheMaximum() {
        int max = releaseProperties.getMaxConfirmationRequests();
        UUID id = insertDelivered("DELIVERED", base.plus(Duration.ofDays(1)));

        // The server "slept" for days; the startup run catches up.
        clock.set(base.plus(Duration.ofDays(5)));
        publishApplicationReady();

        assertThat(stateOf(id)).isEqualTo("DELIVERED");
        assertThat(requestCountOf(id)).isEqualTo(1);
        assertThat(notifier.requestCount(id)).isEqualTo(1);

        // Same moment again: the interval has not passed, nothing changes (idempotent run).
        releaseJob.runOnce();
        assertThat(requestCountOf(id)).isEqualTo(1);

        for (int expected = 2; expected <= max; expected++) {
            clock.advance(INTERVAL);
            releaseJob.runOnce();
            assertThat(requestCountOf(id)).isEqualTo(expected);
            assertThat(stateOf(id)).isEqualTo("DELIVERED");
        }

        clock.advance(INTERVAL);
        releaseJob.runOnce();

        assertThat(stateOf(id)).isEqualTo("RELEASABLE");
        assertThat(notifier.requestCount(id)).isEqualTo(max);
        assertThat(auditCount(id, ReleaseJob.CONFIRMATION_REQUESTED)).isEqualTo(max);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_entries WHERE order_id = ? "
                + "AND actor_type = 'SYSTEM' AND from_state = 'DELIVERED' AND to_state = 'RELEASABLE'",
                Integer.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT releasable_at FROM orders WHERE id = ?", Timestamp.class, id))
                .isNotNull();
    }

    @Test
    void failedNotifierAttemptsCountTowardsTheMaximum() {
        int max = releaseProperties.getMaxConfirmationRequests();
        UUID id = insertDelivered("DELIVERED", base.plus(Duration.ofDays(1)));
        notifier.failFor(id);

        clock.set(base.plus(Duration.ofDays(5)));
        for (int i = 0; i < max; i++) {
            releaseJob.runOnce();
            clock.advance(INTERVAL);
        }
        assertThat(requestCountOf(id)).isEqualTo(max);
        assertThat(notifier.requestCount(id)).isEqualTo(max);
        assertThat(auditCount(id, ReleaseJob.CONFIRMATION_REQUEST_FAILED)).isEqualTo(max);
        assertThat(auditCount(id, ReleaseJob.CONFIRMATION_REQUESTED)).isZero();
        assertThat(stateOf(id)).isEqualTo("DELIVERED");

        releaseJob.runOnce();
        assertThat(stateOf(id)).isEqualTo("RELEASABLE");
    }

    @Test
    void oneFailingOrderDoesNotStopTheOthers() {
        UUID bad = insertDelivered("DELIVERED", base.plus(Duration.ofDays(1)));
        UUID goodOne = insertDelivered("DELIVERED", base.plus(Duration.ofDays(1).plusSeconds(1)));
        UUID goodTwo = insertDelivered("DELIVERED", base.plus(Duration.ofDays(1).plusSeconds(2)));

        // The audit insert for the bad order fails, so its transaction rolls back.
        jdbc.execute("CREATE OR REPLACE FUNCTION it_fail_audit() RETURNS trigger AS $$ BEGIN "
                + "RAISE EXCEPTION 'injected audit failure'; END; $$ LANGUAGE plpgsql");
        jdbc.execute("CREATE TRIGGER it_fail_audit_trigger BEFORE INSERT ON audit_entries "
                + "FOR EACH ROW WHEN (NEW.order_id = '" + bad + "') EXECUTE FUNCTION it_fail_audit()");
        try {
            clock.set(base.plus(Duration.ofDays(5)));
            publishApplicationReady();

            assertThat(requestCountOf(bad)).isZero();
            assertThat(requestCountOf(goodOne)).isEqualTo(1);
            assertThat(requestCountOf(goodTwo)).isEqualTo(1);
            assertThat(auditCount(bad, ReleaseJob.CONFIRMATION_REQUESTED)).isZero();
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS it_fail_audit_trigger ON audit_entries");
            jdbc.execute("DROP FUNCTION IF EXISTS it_fail_audit()");
        }

        // Next run picks the failed order up.
        releaseJob.runOnce();
        assertThat(requestCountOf(bad)).isEqualTo(1);
        assertThat(requestCountOf(goodOne)).isEqualTo(1);
    }

    @Test
    void disputedAndStillOpenOrdersAreLeftUntouched() {
        UUID disputed = insertDelivered("DISPUTED", base.plus(Duration.ofDays(1)));
        UUID open = insertDelivered("DELIVERED", base.plus(Duration.ofDays(10)));

        clock.set(base.plus(Duration.ofDays(5)));
        publishApplicationReady();
        for (int i = 0; i < 6; i++) {
            clock.advance(INTERVAL);
            releaseJob.runOnce();
        }

        assertThat(stateOf(disputed)).isEqualTo("DISPUTED");
        assertThat(requestCountOf(disputed)).isZero();
        assertThat(stateOf(open)).isEqualTo("DELIVERED");
        assertThat(requestCountOf(open)).isZero();
        assertThat(notifier.requests()).isEqualTo(List.of());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_entries", Integer.class)).isZero();
    }
}
