package com.kiosq.release.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.kiosq.notify.StubNotifier;
import com.kiosq.support.AbstractPostgresIT;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/**
 * The beta setting (RELEASE_MAX_CONFIRMATION_REQUESTS=0): the 24-hour window is the only rule. An overdue
 * DELIVERED order goes straight to RELEASABLE without asking the buyer, and an order still inside its window is
 * left alone. Needs Docker.
 */
@TestPropertySource(properties = "kiosq.release.max-confirmation-requests=0")
class ReleaseJobZeroRequestsIT extends AbstractPostgresIT {

    @Autowired
    private ReleaseJob releaseJob;

    @Autowired
    private StubNotifier notifier;

    private JdbcTemplate jdbc;
    private UUID sellerId;
    private UUID productId;
    private Instant base;

    @BeforeEach
    void setUp() {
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

    private UUID insertDelivered(Instant deadline) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO orders (id, product_id, seller_id, state, item_price_kobo, buyer_fee_kobo, "
                        + "seller_fee_kobo, total_kobo, buyer_name, buyer_phone, delivery_address, "
                        + "access_token_hash, payment_reference, created_at, expires_at, paid_at, delivered_at, "
                        + "inspection_deadline) "
                        + "VALUES (?, ?, ?, 'DELIVERED', 1000000, 0, 0, 1000000, 'Buyer', '08000000000', 'Lagos', "
                        + "?, ?, ?, ?, ?, ?, ?)",
                id, productId, sellerId, "a".repeat(64), "ref-" + id,
                Timestamp.from(base), Timestamp.from(base.plusSeconds(1800)), Timestamp.from(base),
                Timestamp.from(deadline.minus(Duration.ofHours(24))), Timestamp.from(deadline));
        return id;
    }

    private String stateOf(UUID id) {
        return jdbc.queryForObject("SELECT state FROM orders WHERE id = ?", String.class, id);
    }

    @Test
    void overdueOrderIsReleasedWithoutAskingTheBuyer() {
        UUID overdue = insertDelivered(base.plus(Duration.ofDays(1)));
        UUID stillInWindow = insertDelivered(base.plus(Duration.ofDays(3)));

        clock.set(base.plus(Duration.ofDays(2)));
        releaseJob.runOnce();

        assertThat(stateOf(overdue)).isEqualTo("RELEASABLE");
        assertThat(notifier.requestCount(overdue)).isZero();
        assertThat(jdbc.queryForObject("SELECT confirm_request_count FROM orders WHERE id = ?",
                Integer.class, overdue)).isZero();
        assertThat(stateOf(stillInWindow)).isEqualTo("DELIVERED");

        // Running again changes nothing.
        releaseJob.runOnce();
        assertThat(stateOf(overdue)).isEqualTo("RELEASABLE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_entries WHERE order_id = ? "
                + "AND from_state = 'DELIVERED' AND to_state = 'RELEASABLE'", Integer.class, overdue)).isEqualTo(1);
    }
}
