package com.kiosq.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kiosq.support.AbstractPostgresIT;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import java.util.stream.Stream;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * Admin paths and role separation, end to end through the real security chain and PostgreSQL.
 *
 * <p>Requires Docker (Testcontainers). Tokens are signed with the test {@code kiosq.security.jwt-secret}
 * set in {@link AbstractPostgresIT}.
 *
 * <p>Validates: Requirements 1.13, 12.9, 13.4, 16.18
 */
@AutoConfigureMockMvc
class AdminRoleIntegrationIT extends AbstractPostgresIT {

    private static final String JWT_SECRET = "test-jwt-secret-test-jwt-secret-test-jwt-secret-1234567890";
    private static final SecretKey KEY = Keys.hmacShaKeyFor(JWT_SECRET.getBytes(StandardCharsets.UTF_8));

    @Autowired
    private MockMvc mvc;

    private JdbcTemplate jdbc() {
        return new JdbcTemplate(dataSource);
    }

    // ---------- helpers ----------

    private static String token(String role, UUID subject) {
        Date now = new Date();
        return Jwts.builder()
                .subject(subject.toString())
                .claim("role", role)
                .issuedAt(now)
                .expiration(new Date(now.getTime() + 3_600_000L))
                .signWith(KEY)
                .compact();
    }

    private static String bearer(String role, UUID subject) {
        return "Bearer " + token(role, subject);
    }

    private UUID insertAdmin() {
        UUID id = UUID.randomUUID();
        jdbc().update("INSERT INTO admins (id, email, password_hash) VALUES (?, ?, 'h')", id, id + "@admin.test");
        return id;
    }

    private UUID insertSeller() {
        UUID id = UUID.randomUUID();
        jdbc().update("INSERT INTO sellers (id, email, password_hash, display_name, bank_name, account_number, "
                + "account_name) VALUES (?, ?, 'h', 'Seller', 'Test Bank', '0123456789', 'Seller Name')",
                id, id + "@example.com");
        return id;
    }

    private UUID insertProduct(UUID sellerId) {
        UUID id = UUID.randomUUID();
        jdbc().update("INSERT INTO products (id, seller_id, name, asking_price_kobo, floor_price_kobo) "
                + "VALUES (?, ?, 'Item', 500000, 300000)", id, sellerId);
        return id;
    }

    /** Inserts an order in the given state with a payment reference and a PAYMENT_RECEIVED ledger row. */
    private UUID insertOrder(UUID sellerId, String state, boolean pinLocked) {
        UUID productId = insertProduct(sellerId);
        UUID id = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc().update("INSERT INTO orders (id, product_id, seller_id, state, item_price_kobo, buyer_fee_kobo, "
                + "seller_fee_kobo, total_kobo, buyer_name, buyer_phone, delivery_address, access_token_hash, "
                + "payment_reference, failed_pin_attempts, pin_locked, expires_at, paid_at, releasable_at) "
                + "VALUES (?, ?, ?, ?, 500000, 0, 0, 500000, 'Buyer', '08000000000', 'Lagos', ?, ?, ?, ?, ?, ?, ?)",
                id, productId, sellerId, state, "a".repeat(64), "ref-" + id, pinLocked ? 5 : 0, pinLocked,
                now, now, "RELEASABLE".equals(state) ? now : null);
        jdbc().update("INSERT INTO ledger_entries (order_id, entry_type, amount_kobo, idempotency_key) "
                + "VALUES (?, 'PAYMENT_RECEIVED', 500000, ?)", id, id + ":PAYMENT_RECEIVED");
        if (pinLocked) {
            jdbc().update("UPDATE orders SET pin_ciphertext = ?, pin_iv = ?, pin_tag = ? WHERE id = ?",
                    new byte[4], new byte[12], new byte[16], id);
        }
        return id;
    }

    private UUID insertOpenDispute(UUID orderId) {
        UUID id = UUID.randomUUID();
        jdbc().update("INSERT INTO disputes (id, order_id, reason) VALUES (?, ?, 'NOT_DELIVERED_OR_DELAYED')",
                id, orderId);
        return id;
    }

    private MockHttpServletRequestBuilder request(Endpoint e) {
        MockHttpServletRequestBuilder b = MockMvcRequestBuilders.request(e.method(), e.path());
        if (e.body() != null) {
            b.contentType(MediaType.APPLICATION_JSON).content(e.body());
        }
        return b;
    }

    private String queryString(String sql, Object... args) {
        return jdbc().queryForObject(sql, String.class, args);
    }

    record Endpoint(String name, HttpMethod method, String path, String body) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Arguments> adminEndpoints() {
        UUID id = UUID.randomUUID();
        return Stream.of(
                new Endpoint("payout queue", HttpMethod.GET, "/api/v1/admin/payouts", null),
                new Endpoint("mark-paid", HttpMethod.POST, "/api/v1/admin/payouts/" + id + "/mark-paid",
                        "{\"transferReference\":\"TRF-1\"}"),
                new Endpoint("dispute list", HttpMethod.GET, "/api/v1/admin/disputes", null),
                new Endpoint("resolve dispute", HttpMethod.POST, "/api/v1/admin/disputes/" + id + "/resolve",
                        "{\"decision\":\"RELEASE\"}"),
                new Endpoint("unlock pin", HttpMethod.POST, "/api/v1/admin/orders/" + id + "/unlock-pin", null))
                .map(Arguments::of);
    }

    // ---------- 401 / 403 on every admin path (1.13, 16.18) ----------

    @ParameterizedTest(name = "{0}: 401 without a token")
    @MethodSource("adminEndpoints")
    void adminPathWithoutTokenIs401(Endpoint endpoint) throws Exception {
        mvc.perform(request(endpoint))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @ParameterizedTest(name = "{0}: 403 with a seller token")
    @MethodSource("adminEndpoints")
    void adminPathWithSellerTokenIs403(Endpoint endpoint) throws Exception {
        UUID sellerId = insertSeller();
        mvc.perform(request(endpoint).header("Authorization", bearer("SELLER", sellerId)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    // ---------- mismatched sub gives 401 (1.13, 16.18) ----------

    @ParameterizedTest(name = "{0}: 401 for an ADMIN token whose sub is a seller id")
    @MethodSource("adminEndpoints")
    void adminRoleWithSellerIdIs401(Endpoint endpoint) throws Exception {
        UUID sellerId = insertSeller();
        insertAdmin();
        mvc.perform(request(endpoint).header("Authorization", bearer("ADMIN", sellerId)))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest(name = "{0}: 401 for a SELLER token whose sub is an admin id")
    @MethodSource("adminEndpoints")
    void sellerRoleWithAdminIdIs401(Endpoint endpoint) throws Exception {
        UUID adminId = insertAdmin();
        mvc.perform(request(endpoint).header("Authorization", bearer("SELLER", adminId)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void sellerPathWithAdminTokenIs403AndWithMismatchedSubIs401() throws Exception {
        UUID adminId = insertAdmin();
        UUID sellerId = insertSeller();
        mvc.perform(MockMvcRequestBuilders.get("/api/v1/seller/orders")
                        .header("Authorization", bearer("ADMIN", adminId)))
                .andExpect(status().isForbidden());
        mvc.perform(MockMvcRequestBuilders.get("/api/v1/seller/orders")
                        .header("Authorization", bearer("SELLER", adminId)))
                .andExpect(status().isUnauthorized());
        mvc.perform(MockMvcRequestBuilders.get("/api/v1/seller/orders")
                        .header("Authorization", bearer("ADMIN", sellerId)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tokenSignedWithAnotherKeyIs401() throws Exception {
        UUID adminId = insertAdmin();
        SecretKey other = Keys.hmacShaKeyFor(
                "another-secret-another-secret-another-secret-0000".getBytes(StandardCharsets.UTF_8));
        String forged = Jwts.builder().subject(adminId.toString()).claim("role", "ADMIN").signWith(other).compact();
        mvc.perform(MockMvcRequestBuilders.get("/api/v1/admin/payouts")
                        .header("Authorization", "Bearer " + forged))
                .andExpect(status().isUnauthorized());
    }

    // ---------- admin actions store an existing admins.id (12.9, 13.4) ----------

    @Test
    void markPaidStoresAdminIdOnOrderAndAudit() throws Exception {
        UUID adminId = insertAdmin();
        UUID orderId = insertOrder(insertSeller(), "RELEASABLE", false);

        mvc.perform(MockMvcRequestBuilders.get("/api/v1/admin/payouts")
                        .header("Authorization", bearer("ADMIN", adminId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].orderId").value(orderId.toString()));

        mvc.perform(MockMvcRequestBuilders.post("/api/v1/admin/payouts/" + orderId + "/mark-paid")
                        .header("Authorization", bearer("ADMIN", adminId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"transferReference\":\"TRF-100\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PAID_OUT"));

        assertThat(queryString("SELECT paid_out_by::text FROM orders WHERE id = ?", orderId))
                .isEqualTo(adminId.toString());
        assertThat(jdbc().queryForObject("SELECT count(*) FROM admins WHERE id = "
                + "(SELECT paid_out_by FROM orders WHERE id = ?)", Long.class, orderId)).isEqualTo(1L);
        assertThat(queryString("SELECT admin_id::text FROM audit_entries WHERE order_id = ? "
                + "AND to_state = 'PAID_OUT'", orderId)).isEqualTo(adminId.toString());
    }

    @Test
    void refundResolutionStoresAdminIdOnDisputeAndAudit() throws Exception {
        UUID adminId = insertAdmin();
        UUID orderId = insertOrder(insertSeller(), "DISPUTED", false);
        UUID disputeId = insertOpenDispute(orderId);

        mvc.perform(MockMvcRequestBuilders.get("/api/v1/admin/disputes")
                        .header("Authorization", bearer("ADMIN", adminId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(disputeId.toString()));

        mvc.perform(MockMvcRequestBuilders.post("/api/v1/admin/disputes/" + disputeId + "/resolve")
                        .header("Authorization", bearer("ADMIN", adminId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"REFUND\",\"refundTransferReference\":\"RFD-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED_REFUND"));

        assertThat(queryString("SELECT resolved_by::text FROM disputes WHERE id = ?", disputeId))
                .isEqualTo(adminId.toString());
        assertThat(queryString("SELECT state FROM orders WHERE id = ?", orderId)).isEqualTo("REFUNDED");
        assertThat(queryString("SELECT admin_id::text FROM audit_entries WHERE order_id = ? "
                + "AND to_state = 'REFUNDED'", orderId)).isEqualTo(adminId.toString());
    }

    @Test
    void releaseResolutionStoresAdminIdOnDisputeAndAudit() throws Exception {
        UUID adminId = insertAdmin();
        UUID orderId = insertOrder(insertSeller(), "DISPUTED", false);
        UUID disputeId = insertOpenDispute(orderId);

        mvc.perform(MockMvcRequestBuilders.post("/api/v1/admin/disputes/" + disputeId + "/resolve")
                        .header("Authorization", bearer("ADMIN", adminId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"RELEASE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED_RELEASE"));

        assertThat(queryString("SELECT resolved_by::text FROM disputes WHERE id = ?", disputeId))
                .isEqualTo(adminId.toString());
        assertThat(queryString("SELECT admin_id::text FROM audit_entries WHERE order_id = ? "
                + "AND to_state = 'RELEASABLE'", orderId)).isEqualTo(adminId.toString());
    }

    @Test
    void unlockPinStoresAdminIdInAudit() throws Exception {
        UUID adminId = insertAdmin();
        UUID orderId = insertOrder(insertSeller(), "PAID", true);

        mvc.perform(MockMvcRequestBuilders.post("/api/v1/admin/orders/" + orderId + "/unlock-pin")
                        .header("Authorization", bearer("ADMIN", adminId)))
                .andExpect(status().isNoContent());

        assertThat(queryString("SELECT admin_id::text FROM audit_entries WHERE order_id = ? "
                + "AND action = 'PIN_UNLOCKED'", orderId)).isEqualTo(adminId.toString());
        assertThat(jdbc().queryForObject("SELECT pin_locked FROM orders WHERE id = ?", Boolean.class, orderId))
                .isFalse();
    }
}
