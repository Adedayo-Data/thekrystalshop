package com.kiosq.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kiosq.order.service.TokenService;
import com.kiosq.security.crypto.PinCrypto;
import com.kiosq.security.crypto.PinEncryptionKeyProvider;
import com.kiosq.support.AbstractPostgresIT;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Buyer actions and delivery PIN handling, end to end through MockMvc, the real security chain and PostgreSQL.
 * Needs Docker (Testcontainers). Not executed in an environment without Docker.
 *
 * <p>Validates: Requirements 9.5, 9.6, 9.7, 9.12, 10.10, 15.12
 */
@AutoConfigureMockMvc
class BuyerActionPinIntegrationIT extends AbstractPostgresIT {

    private static final String JWT_SECRET = "test-jwt-secret-test-jwt-secret-test-jwt-secret-1234567890";
    private static final SecretKey KEY = Keys.hmacShaKeyFor(JWT_SECRET.getBytes(StandardCharsets.UTF_8));
    private static final String PIN = "1234";

    @Autowired MockMvc mvc;
    @Autowired TokenService tokenService;
    @Autowired PinEncryptionKeyProvider keyProvider;

    // ---------- helpers ----------

    private JdbcTemplate jdbc() {
        return new JdbcTemplate(dataSource);
    }

    private static String bearer(String role, UUID subject) {
        Date now = new Date();
        String jwt = Jwts.builder().subject(subject.toString()).claim("role", role).issuedAt(now)
                .expiration(new Date(now.getTime() + 3_600_000L)).signWith(KEY).compact();
        return "Bearer " + jwt;
    }

    private UUID insertSeller() {
        UUID id = UUID.randomUUID();
        jdbc().update("INSERT INTO sellers (id, email, password_hash, display_name, bank_name, account_number, "
                + "account_name) VALUES (?, ?, 'h', 'Seller', 'Test Bank', '0123456789', 'Seller Name')",
                id, id + "@example.com");
        return id;
    }

    private UUID insertAdmin() {
        UUID id = UUID.randomUUID();
        jdbc().update("INSERT INTO admins (id, email, password_hash) VALUES (?, ?, 'h')", id, id + "@admin.test");
        return id;
    }

    /** Inserts an order owned by the seller. The PIN is {@link #PIN} sealed for this order. */
    private UUID insertOrder(UUID sellerId, String state, int failedAttempts, String token) {
        UUID productId = UUID.randomUUID();
        jdbc().update("INSERT INTO products (id, seller_id, name, asking_price_kobo, floor_price_kobo) "
                + "VALUES (?, ?, 'Item', 500000, 300000)", productId, sellerId);
        UUID id = UUID.randomUUID();
        Instant now = clock.instant();
        PinCrypto.Sealed sealed = PinCrypto.encrypt(keyProvider.getKey(), id, PIN);
        boolean delivered = "DELIVERED".equals(state);
        jdbc().update("INSERT INTO orders (id, product_id, seller_id, state, item_price_kobo, buyer_fee_kobo, "
                + "seller_fee_kobo, total_kobo, buyer_name, buyer_phone, delivery_address, access_token_hash, "
                + "payment_reference, expires_at, paid_at, pin_ciphertext, pin_iv, pin_tag, failed_pin_attempts, "
                + "pin_locked, delivered_at, inspection_deadline, releasable_at) "
                + "VALUES (?, ?, ?, ?, 500000, 0, 0, 500000, 'Buyer', '08000000000', 'Lagos', ?, ?, ?, ?, ?, ?, ?, "
                + "?, ?, ?, ?, ?)",
                id, productId, sellerId, state, tokenService.hash(token), "ref-" + id,
                Timestamp.from(now.plus(Duration.ofDays(1))), Timestamp.from(now),
                sealed.ciphertext(), sealed.iv(), sealed.tag(), failedAttempts, failedAttempts >= 5,
                delivered ? Timestamp.from(now) : null,
                delivered ? Timestamp.from(now.plus(Duration.ofHours(24))) : null,
                "RELEASABLE".equals(state) ? Timestamp.from(now) : null);
        return id;
    }

    private String state(UUID id) {
        return jdbc().queryForObject("SELECT state FROM orders WHERE id = ?", String.class, id);
    }

    private int attempts(UUID id) {
        return jdbc().queryForObject("SELECT failed_pin_attempts FROM orders WHERE id = ?", Integer.class, id);
    }

    private long auditCount(UUID orderId, String action) {
        return jdbc().queryForObject("SELECT count(*) FROM audit_entries WHERE order_id = ? AND action = ?",
                Long.class, orderId, action);
    }

    private static String pinBody(String pin) {
        return "{\"pin\":\"" + pin + "\"}";
    }

    private org.springframework.test.web.servlet.ResultActions deliver(UUID sellerId, UUID orderId, String pin)
            throws Exception {
        return mvc.perform(post("/api/v1/seller/orders/{id}/deliver", orderId)
                .header("Authorization", bearer("SELLER", sellerId))
                .contentType(MediaType.APPLICATION_JSON).content(pinBody(pin)));
    }

    private String viewPin(UUID orderId, String token) throws Exception {
        String body = mvc.perform(get("/api/v1/orders/{id}", orderId).header(TokenService.HEADER, token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).get("deliveryPin").asText();
    }

    // ---------- admin unlock (9.12, 9.7) ----------

    @Test
    void adminUnlockIssuesNewPinAndOldPinFails() throws Exception {
        UUID sellerId = insertSeller();
        UUID adminId = insertAdmin();
        UUID orderId = insertOrder(sellerId, "DISPATCHED", 5, "tok-unlock");
        String newPin = PIN;

        // A new random PIN can equal the old one (1 in 10,000); lock again and retry until it differs.
        for (int i = 0; i < 5 && newPin.equals(PIN); i++) {
            mvc.perform(post("/api/v1/admin/orders/{id}/unlock-pin", orderId)
                    .header("Authorization", bearer("ADMIN", adminId))).andExpect(status().isNoContent());
            newPin = viewPin(orderId, "tok-unlock");
            if (newPin.equals(PIN)) {
                jdbc().update("UPDATE orders SET failed_pin_attempts = 5, pin_locked = TRUE WHERE id = ?", orderId);
            }
        }
        assertThat(newPin).isNotEqualTo(PIN);
        assertThat(attempts(orderId)).isZero();
        assertThat(jdbc().queryForObject("SELECT pin_locked FROM orders WHERE id = ?", Boolean.class, orderId))
                .isFalse();

        // The old PIN now fails and counts as an attempt.
        deliver(sellerId, orderId, PIN)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("PIN_INCORRECT"));
        assertThat(attempts(orderId)).isEqualTo(1);
        assertThat(state(orderId)).isEqualTo("DISPATCHED");

        // The new PIN works.
        deliver(sellerId, orderId, newPin).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("DELIVERED"));
        assertThat(state(orderId)).isEqualTo("DELIVERED");
        assertThat(auditCount(orderId, "PIN_UNLOCKED")).isGreaterThanOrEqualTo(1);
    }

    // ---------- attempt counting and lock (9.5, 9.6) ----------

    @Test
    void fiveWrongPinsLockTheOrderAndTheCorrectPinIsThenRefused() throws Exception {
        UUID sellerId = insertSeller();
        UUID orderId = insertOrder(sellerId, "DISPATCHED", 0, "tok-lock");

        for (int i = 1; i <= 5; i++) {
            deliver(sellerId, orderId, "0000".equals(PIN) ? "9999" : "0000")
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.code").value("PIN_INCORRECT"));
            assertThat(attempts(orderId)).isEqualTo(i);
        }
        assertThat(auditCount(orderId, "PIN_LOCKED")).isEqualTo(1);

        deliver(sellerId, orderId, PIN)
                .andExpect(status().isLocked())
                .andExpect(jsonPath("$.code").value("ORDER_LOCKED"));
        assertThat(attempts(orderId)).isEqualTo(5);
        assertThat(state(orderId)).isEqualTo("DISPATCHED");
    }

    @Test
    void wrongSellerLeavesAttemptCountUnchanged() throws Exception {
        UUID owner = insertSeller();
        UUID other = insertSeller();
        UUID orderId = insertOrder(owner, "DISPATCHED", 2, "tok-other");

        deliver(other, orderId, "0000".equals(PIN) ? "9999" : "0000")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        assertThat(attempts(orderId)).isEqualTo(2);
        assertThat(state(orderId)).isEqualTo("DISPATCHED");
    }

    @Test
    void wrongStateLeavesAttemptCountUnchanged() throws Exception {
        UUID sellerId = insertSeller();
        UUID orderId = insertOrder(sellerId, "PAID", 2, "tok-state");

        deliver(sellerId, orderId, "0000".equals(PIN) ? "9999" : "0000")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_TRANSITION"));

        assertThat(attempts(orderId)).isEqualTo(2);
        assertThat(state(orderId)).isEqualTo("PAID");
    }

    @Test
    void malformedPinLeavesAttemptCountUnchanged() throws Exception {
        UUID sellerId = insertSeller();
        UUID orderId = insertOrder(sellerId, "DISPATCHED", 1, "tok-shape");

        deliver(sellerId, orderId, "12a4")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        assertThat(attempts(orderId)).isEqualTo(1);
    }

    // ---------- decrypt failure (15.12) ----------

    @Test
    void decryptFailureReturnsInternalErrorLeavesOrderUnchangedAndKeepsOneAuditRow() throws Exception {
        UUID sellerId = insertSeller();
        UUID orderId = insertOrder(sellerId, "DISPATCHED", 0, "tok-corrupt");
        jdbc().update("UPDATE orders SET pin_ciphertext = decode('deadbeef', 'hex') WHERE id = ?", orderId);
        String before = jdbc().queryForObject(
                "SELECT state || ':' || failed_pin_attempts || ':' || pin_locked FROM orders WHERE id = ?",
                String.class, orderId);

        mvc.perform(get("/api/v1/orders/{id}", orderId).header(TokenService.HEADER, "tok-corrupt"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));

        String after = jdbc().queryForObject(
                "SELECT state || ':' || failed_pin_attempts || ':' || pin_locked FROM orders WHERE id = ?",
                String.class, orderId);
        assertThat(after).isEqualTo(before);
        assertThat(auditCount(orderId, "PIN_DECRYPT_FAILED")).isEqualTo(1);
    }

    // ---------- disputed order and the payout queue (10.10) ----------

    @Test
    void disputedOrderIsAbsentFromPayoutQueueWhileReleasableOrderIsListed() throws Exception {
        UUID sellerId = insertSeller();
        UUID adminId = insertAdmin();
        UUID disputed = insertOrder(sellerId, "DELIVERED", 0, "tok-dispute");
        UUID releasable = insertOrder(sellerId, "RELEASABLE", 0, "tok-release");

        mvc.perform(post("/api/v1/orders/{id}/disputes", disputed).header(TokenService.HEADER, "tok-dispute")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"NOT_DELIVERED_OR_DELAYED\",\"note\":\"Nothing arrived\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("DISPUTED"));
        assertThat(state(disputed)).isEqualTo("DISPUTED");

        String queue = mvc.perform(get("/api/v1/admin/payouts").header("Authorization", bearer("ADMIN", adminId)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(queue).contains(releasable.toString()).doesNotContain(disputed.toString());
    }
}
