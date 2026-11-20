package com.kiosq.seller;

import static org.assertj.core.api.Assertions.assertThat;

import com.kiosq.seller.dto.DashboardSummary;
import com.kiosq.seller.repository.DashboardQueryRepository;
import com.kiosq.support.SharedPostgres;
import java.math.BigInteger;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Feature: 02-mvp-auth-catalog, Property 15: Dashboard equals an independent oracle.
 *
 * <p><b>Validates: Requirements 15.2, 15.3, 15.4, 15.5, 15.6, 15.7, 15.8, 15.9, 15.10, 14.7</b>
 */
class DashboardQueryPropertyTest {

    record Row(String state, long price, long fee, boolean mine) {
    }

    private static final List<String> STATES = List.of("CREATED", "PAID", "DISPATCHED", "DELIVERED",
            "RELEASABLE", "PAID_OUT", "DISPUTED", "REFUNDED", "CANCELLED", "EXPIRED");
    private static final Set<String> LOCKED = Set.of("PAID", "DISPATCHED", "DELIVERED", "DISPUTED");
    private static final Set<String> NO_REF = Set.of("CREATED", "EXPIRED", "CANCELLED");

    private static final JdbcTemplate JDBC = new JdbcTemplate(new DriverManagerDataSource(
            SharedPostgres.jdbcUrl(), SharedPostgres.username(), SharedPostgres.password()));
    private static final DashboardQueryRepository REPO = new DashboardQueryRepository(JDBC);

    @Provide
    Arbitrary<List<Row>> rows() {
        Arbitrary<Long> price = Arbitraries.oneOf(
                Arbitraries.longs().between(0, 5_000_000),
                Arbitraries.longs().between(0, 100_000_000_000_000_000L));
        Arbitrary<Row> row = Arbitraries.of(STATES).flatMap(state -> price.flatMap(p ->
                Arbitraries.longs().between(0, p).flatMap(f ->
                        Arbitraries.of(true, false).map(mine -> new Row(state, p, f, mine)))));
        return row.list().ofMaxSize(40);
    }

    @Property(tries = 500)
    void dashboardEqualsOracle(@ForAll("rows") List<Row> rows) {
        JDBC.update("DELETE FROM orders");
        JDBC.update("DELETE FROM products");
        JDBC.update("DELETE FROM sellers");
        UUID me = seller("me");
        UUID other = seller("other");
        UUID myProduct = product(me);
        UUID otherProduct = product(other);

        int n = 0;
        for (Row r : rows) {
            insertOrder(r.mine() ? me : other, r.mine() ? myProduct : otherProduct, r, n++);
        }

        BigInteger locked = BigInteger.ZERO;
        BigInteger available = BigInteger.ZERO;
        long awaiting = 0;
        long completed = 0;
        for (Row r : rows) {
            if (!r.mine()) {
                continue;
            }
            BigInteger net = BigInteger.valueOf(r.price()).subtract(BigInteger.valueOf(r.fee()));
            if (LOCKED.contains(r.state())) {
                locked = locked.add(net);
            }
            if (r.state().equals("RELEASABLE")) {
                available = available.add(net);
            }
            if (r.state().equals("DISPATCHED")) {
                awaiting++;
            }
            if (r.state().equals("PAID_OUT")) {
                completed++;
            }
        }

        DashboardSummary s = REPO.summarize(me);
        assertThat(BigInteger.valueOf(s.lockedInEscrowKobo())).isEqualTo(locked);
        assertThat(BigInteger.valueOf(s.availablePayoutKobo())).isEqualTo(available);
        assertThat(s.awaitingPinCount()).isEqualTo(awaiting);
        assertThat(s.dealsCompletedCount()).isEqualTo(completed);

        // The other seller's orders never change my result: remove them and compare.
        JDBC.update("DELETE FROM orders WHERE seller_id = ?", other);
        assertThat(REPO.summarize(me)).isEqualTo(s);
    }

    private static UUID seller(String tag) {
        UUID id = UUID.randomUUID();
        JDBC.update("INSERT INTO sellers (id, email, password_hash, display_name, store_name) VALUES (?,?,?,?,?)",
                id, tag + "-" + id + "@example.com", "$2a$10$x", tag, tag);
        return id;
    }

    private static UUID product(UUID sellerId) {
        UUID id = UUID.randomUUID();
        JDBC.update("INSERT INTO products (id, seller_id, name, asking_price_kobo, floor_price_kobo) VALUES (?,?,?,?,?)",
                id, sellerId, "p", 0L, 0L);
        return id;
    }

    private static void insertOrder(UUID sellerId, UUID productId, Row r, int n) {
        UUID id = UUID.randomUUID();
        String ref = NO_REF.contains(r.state()) ? null : "ref-" + id;
        JDBC.update("""
                INSERT INTO orders (id, product_id, seller_id, state, item_price_kobo, buyer_fee_kobo,
                  seller_fee_kobo, total_kobo, buyer_name, buyer_phone, delivery_address,
                  access_token_hash, payment_reference, expires_at)
                VALUES (?,?,?,?,?,0,?,?,?,?,?,?,?,?)
                """,
                id, productId, sellerId, r.state(), r.price(), r.fee(), r.price(),
                "Buyer", "08031234567", "Address", "0".repeat(64), ref,
                Timestamp.from(Instant.now().plusSeconds(1800)));
    }
}
