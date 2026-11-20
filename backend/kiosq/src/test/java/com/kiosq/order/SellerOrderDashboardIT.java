package com.kiosq.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kiosq.support.AbstractPostgresIT;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * Seller order list, order detail and dashboard through the real security chain and PostgreSQL.
 *
 * <p>Validates: Requirements 9.1, 9.2, 9.6, 9.7, 10.3, 10.5, 15.1, 15.12, 4.8, 14.11
 */
@AutoConfigureMockMvc
class SellerOrderDashboardIT extends AbstractPostgresIT {

    private static final SecretKey KEY = Keys.hmacShaKeyFor(
            "test-jwt-secret-test-jwt-secret-test-jwt-secret-1234567890".getBytes(StandardCharsets.UTF_8));
    private static final List<String> VISIBLE =
            List.of("PAID", "DISPATCHED", "DELIVERED", "RELEASABLE", "PAID_OUT", "DISPUTED", "REFUNDED");
    private static final List<String> HIDDEN = List.of("CREATED", "EXPIRED", "CANCELLED");
    private static final List<String> FORBIDDEN_FIELDS = List.of("pin", "pinCiphertext", "failedPinAttempts",
            "accessToken", "accessTokenHash", "paymentReference", "payment_reference", "floorPriceKobo",
            "floorPrice", "buyerFeeKobo", "sellerFeeKobo", "checkoutLink");

    @Autowired
    private MockMvc mvc;

    private JdbcTemplate jdbc() {
        return new JdbcTemplate(dataSource);
    }

    private static String bearer(String role, UUID subject) {
        Date now = new Date();
        return "Bearer " + Jwts.builder().subject(subject.toString()).claim("role", role).issuedAt(now)
                .expiration(new Date(now.getTime() + 3_600_000L)).signWith(KEY).compact();
    }

    private UUID insertSeller() {
        UUID id = UUID.randomUUID();
        jdbc().update("INSERT INTO sellers (id, email, password_hash, display_name) VALUES (?, ?, 'h', 'Seller')",
                id, id + "@example.com");
        return id;
    }

    private UUID insertAdmin() {
        UUID id = UUID.randomUUID();
        jdbc().update("INSERT INTO admins (id, email, password_hash) VALUES (?, ?, 'h')", id, id + "@admin.test");
        return id;
    }

    /** Seeds an order with price 100000 and a seller fee, in the given state. */
    private UUID insertOrder(UUID sellerId, String state, long priceKobo, long sellerFeeKobo, Instant createdAt) {
        UUID productId = UUID.randomUUID();
        jdbc().update("INSERT INTO products (id, seller_id, name, asking_price_kobo, floor_price_kobo) "
                + "VALUES (?, ?, 'Item', ?, 1)", productId, sellerId, priceKobo);
        UUID id = UUID.randomUUID();
        Timestamp created = Timestamp.from(createdAt);
        boolean paid = !HIDDEN.contains(state);
        jdbc().update("INSERT INTO orders (id, product_id, seller_id, state, item_price_kobo, buyer_fee_kobo, "
                + "seller_fee_kobo, total_kobo, buyer_name, buyer_phone, delivery_address, access_token_hash, "
                + "payment_reference, expires_at, created_at, paid_at) "
                + "VALUES (?, ?, ?, ?, ?, 0, ?, ?, 'Buyer', '08000000000', 'Lagos', ?, ?, ?, ?, ?)",
                id, productId, sellerId, state, priceKobo, sellerFeeKobo, priceKobo, "a".repeat(64),
                paid ? "ref-" + id : null, created, created, paid ? created : null);
        return id;
    }

    private UUID insertOrder(UUID sellerId, String state) {
        return insertOrder(sellerId, state, 100_000L, 0L, Instant.now());
    }

    // ---------- list and detail ----------

    @Test
    void listShowsPaidStatesAndHidesUnpaidOnes() throws Exception {
        UUID sellerId = insertSeller();
        List<UUID> visibleIds = new ArrayList<>();
        Instant base = Instant.now().minus(1, ChronoUnit.HOURS);
        int n = 0;
        for (String s : VISIBLE) {
            visibleIds.add(insertOrder(sellerId, s, 100_000L, 0L, base.plusSeconds(n++)));
        }
        for (String s : HIDDEN) {
            insertOrder(sellerId, s, 100_000L, 0L, base.plusSeconds(n++));
        }
        insertOrder(insertSeller(), "PAID");

        MvcResult result = mvc.perform(MockMvcRequestBuilders.get("/api/v1/seller/orders")
                        .header("Authorization", bearer("SELLER", sellerId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(VISIBLE.size()))
                // newest first
                .andExpect(jsonPath("$[0].orderId").value(visibleIds.get(visibleIds.size() - 1).toString()))
                .andReturn();
        assertNoForbiddenFields(result.getResponse().getContentAsString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"PAID", "DISPATCHED", "DELIVERED", "RELEASABLE", "PAID_OUT", "DISPUTED", "REFUNDED"})
    void detailWorksForEachVisibleState(String state) throws Exception {
        UUID sellerId = insertSeller();
        UUID orderId = insertOrder(sellerId, state, 100_000L, 2_000L, Instant.now());

        MvcResult result = mvc.perform(MockMvcRequestBuilders.get("/api/v1/seller/orders/" + orderId)
                        .header("Authorization", bearer("SELLER", sellerId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value(state))
                .andExpect(jsonPath("$.buyerName").value("Buyer"))
                .andExpect(jsonPath("$.buyerPhone").value("08000000000"))
                .andExpect(jsonPath("$.deliveryAddress").value("Lagos"))
                .andExpect(jsonPath("$.payoutKobo").value(98_000))
                .andReturn();
        assertNoForbiddenFields(result.getResponse().getContentAsString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"CREATED", "EXPIRED", "CANCELLED"})
    void unpaidOrderDetailIs404(String state) throws Exception {
        UUID sellerId = insertSeller();
        UUID orderId = insertOrder(sellerId, state);
        mvc.perform(MockMvcRequestBuilders.get("/api/v1/seller/orders/" + orderId)
                        .header("Authorization", bearer("SELLER", sellerId)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void otherSellersMissingAndMalformedIdsAllGive404() throws Exception {
        UUID sellerId = insertSeller();
        UUID others = insertOrder(insertSeller(), "PAID");
        for (String id : List.of(others.toString(), UUID.randomUUID().toString(), "not-a-uuid")) {
            mvc.perform(MockMvcRequestBuilders.get("/api/v1/seller/orders/" + id)
                            .header("Authorization", bearer("SELLER", sellerId)))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        }
    }

    // ---------- dashboard ----------

    @Test
    void dashboardMatchesSeededOrders() throws Exception {
        UUID sellerId = insertSeller();
        insertOrder(sellerId, "PAID", 100_000L, 1_000L, Instant.now());        // escrow 99000
        insertOrder(sellerId, "DISPATCHED", 200_000L, 0L, Instant.now());      // escrow 200000, awaiting PIN
        insertOrder(sellerId, "DELIVERED", 50_000L, 0L, Instant.now());        // escrow 50000
        insertOrder(sellerId, "DISPUTED", 30_000L, 0L, Instant.now());         // escrow 30000
        insertOrder(sellerId, "RELEASABLE", 70_000L, 2_000L, Instant.now());   // payout 68000
        insertOrder(sellerId, "PAID_OUT", 80_000L, 0L, Instant.now());         // completed
        insertOrder(sellerId, "REFUNDED", 90_000L, 0L, Instant.now());
        insertOrder(sellerId, "CREATED", 90_000L, 0L, Instant.now());
        insertOrder(insertSeller(), "RELEASABLE", 500_000L, 0L, Instant.now());

        MvcResult result = mvc.perform(MockMvcRequestBuilders.get("/api/v1/seller/dashboard")
                        .header("Authorization", bearer("SELLER", sellerId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lockedInEscrowKobo").value(99_000L + 200_000L + 50_000L + 30_000L))
                .andExpect(jsonPath("$.availablePayoutKobo").value(68_000L))
                .andExpect(jsonPath("$.awaitingPinCount").value(1))
                .andExpect(jsonPath("$.dealsCompletedCount").value(1))
                .andReturn();
        assertNoForbiddenFields(result.getResponse().getContentAsString());
    }

    @Test
    void dashboardForSellerWithNoOrdersIsAllZero() throws Exception {
        UUID sellerId = insertSeller();
        mvc.perform(MockMvcRequestBuilders.get("/api/v1/seller/dashboard")
                        .header("Authorization", bearer("SELLER", sellerId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lockedInEscrowKobo").value(0))
                .andExpect(jsonPath("$.availablePayoutKobo").value(0))
                .andExpect(jsonPath("$.awaitingPinCount").value(0))
                .andExpect(jsonPath("$.dealsCompletedCount").value(0));
    }

    // ---------- indexes ----------

    @Test
    void v2IndexesExistAndSellerQueriesUseThem() throws Exception {
        List<String> names = jdbc().queryForList("SELECT indexname FROM pg_indexes WHERE indexname IN "
                + "('idx_orders_seller_state','idx_orders_seller_created','idx_products_seller_created')",
                String.class);
        assertThat(names).containsExactlyInAnyOrder("idx_orders_seller_state", "idx_orders_seller_created",
                "idx_products_seller_created");

        UUID sellerId = insertSeller();
        insertOrder(sellerId, "PAID");
        String list = "SELECT * FROM orders WHERE seller_id = '" + sellerId + "' AND state IN ('PAID','RELEASABLE') "
                + "ORDER BY created_at DESC LIMIT 100";
        String dash = "SELECT count(*) FROM orders WHERE seller_id = '" + sellerId + "' AND state = 'PAID_OUT'";
        String products = "SELECT * FROM products WHERE seller_id = '" + sellerId + "' ORDER BY created_at DESC";
        assertThat(plan(list)).contains("idx_orders_seller_");
        assertThat(plan(dash)).contains("idx_orders_seller_");
        assertThat(plan(products)).contains("idx_products_seller_created");
    }

    /** EXPLAIN with sequential scans discouraged, since tiny tables would otherwise always scan. */
    private String plan(String sql) throws Exception {
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            st.execute("SET enable_seqscan = off");
            StringBuilder out = new StringBuilder();
            try (ResultSet rs = st.executeQuery("EXPLAIN " + sql)) {
                while (rs.next()) {
                    out.append(rs.getString(1)).append('\n');
                }
            } finally {
                st.execute("RESET enable_seqscan");
            }
            return out.toString();
        }
    }

    // ---------- auth ----------

    @Test
    void everySellerPathIs401WithoutTokenAnd403ForAdmin() throws Exception {
        UUID adminId = insertAdmin();
        UUID orderId = UUID.randomUUID();
        for (String path : List.of("/api/v1/seller/orders", "/api/v1/seller/orders/" + orderId,
                "/api/v1/seller/dashboard")) {
            mvc.perform(MockMvcRequestBuilders.get(path))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
            mvc.perform(MockMvcRequestBuilders.get(path).header("Authorization", bearer("ADMIN", adminId)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }
    }

    private static void assertNoForbiddenFields(String json) {
        for (String field : FORBIDDEN_FIELDS) {
            assertThat(json).as("field %s", field).doesNotContain("\"" + field + "\"");
        }
    }
}
