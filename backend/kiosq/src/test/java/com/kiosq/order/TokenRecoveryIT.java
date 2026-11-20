package com.kiosq.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kiosq.order.service.TokenService;
import com.kiosq.security.crypto.PinCrypto;
import com.kiosq.security.crypto.PinEncryptionKeyProvider;
import com.kiosq.support.AbstractPostgresIT;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Order token recovery end to end (MockMvc, real security chain, PostgreSQL). Needs Docker.
 *
 * <p>Validates: Requirements 17.1, 17.3, 17.5, 17.7, 17.8, 17.10, 17.11, 14.11
 */
@AutoConfigureMockMvc
class TokenRecoveryIT extends AbstractPostgresIT {

    private static final String PHONE = "08031234567";
    private static final String PIN = "4821";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired MockMvc mvc;
    @Autowired TokenService tokenService;
    @Autowired PinEncryptionKeyProvider keyProvider;

    private JdbcTemplate jdbc() {
        return new JdbcTemplate(dataSource);
    }

    private UUID insertOrder(String state, String token) {
        UUID sellerId = UUID.randomUUID();
        jdbc().update("INSERT INTO sellers (id, email, password_hash, display_name, bank_name, account_number, "
                + "account_name) VALUES (?, ?, 'h', 'Seller', 'Test Bank', '0123456789', 'Seller Name')",
                sellerId, sellerId + "@example.com");
        UUID productId = UUID.randomUUID();
        jdbc().update("INSERT INTO products (id, seller_id, name, asking_price_kobo, floor_price_kobo) "
                + "VALUES (?, ?, 'Item', 500000, 300000)", productId, sellerId);
        UUID id = UUID.randomUUID();
        Instant now = clock.instant();
        boolean neverPaid = List.of("CREATED", "EXPIRED", "CANCELLED").contains(state);
        PinCrypto.Sealed sealed = PinCrypto.encrypt(keyProvider.getKey(), id, PIN);
        jdbc().update("INSERT INTO orders (id, product_id, seller_id, state, item_price_kobo, buyer_fee_kobo, "
                + "seller_fee_kobo, total_kobo, buyer_name, buyer_phone, delivery_address, access_token_hash, "
                + "payment_reference, expires_at, paid_at, pin_ciphertext, pin_iv, pin_tag) "
                + "VALUES (?, ?, ?, ?, 500000, 0, 0, 500000, 'Buyer', ?, 'Lagos', ?, ?, ?, ?, ?, ?, ?)",
                id, productId, sellerId, state, PHONE, tokenService.hash(token),
                neverPaid ? null : "ref-" + id, Timestamp.from(now.plus(Duration.ofDays(1))),
                neverPaid ? null : Timestamp.from(now),
                neverPaid ? null : sealed.ciphertext(), neverPaid ? null : sealed.iv(),
                neverPaid ? null : sealed.tag());
        return id;
    }

    private String hash(UUID id) {
        return jdbc().queryForObject("SELECT access_token_hash FROM orders WHERE id = ?", String.class, id);
    }

    private long auditCount(UUID id) {
        return jdbc().queryForObject(
                "SELECT count(*) FROM audit_entries WHERE order_id = ? AND action = 'ORDER_TOKEN_RECOVERED'",
                Long.class, id);
    }

    private MvcResult recover(String id, String body) throws Exception {
        return mvc.perform(post("/api/v1/orders/{id}/recover-token", id)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
    }

    private static String phoneBody(String phone) {
        return "{\"buyerPhone\":\"" + phone + "\"}";
    }

    private int viewStatus(UUID id, String token) throws Exception {
        return mvc.perform(get("/api/v1/orders/{id}", id).header(TokenService.HEADER, token))
                .andReturn().getResponse().getStatus();
    }

    @Test
    void recoveryRotatesTheTokenInAllowedStates() throws Exception {
        for (String state : List.of("CREATED", "DELIVERED", "DISPUTED")) {
            String oldToken = "old-token-" + state;
            UUID id = insertOrder(state, oldToken);
            assertThat(viewStatus(id, oldToken)).isEqualTo(200);

            MvcResult result = recover(id.toString(), phoneBody(PHONE));
            assertThat(result.getResponse().getStatus()).as(state).isEqualTo(200);
            String raw = result.getResponse().getContentAsString();
            JsonNode node = JSON.readTree(raw);
            String newToken = node.get("accessToken").asText();
            assertThat(node.size()).isEqualTo(1);
            assertThat(raw).doesNotContain(PIN).doesNotContain("deliveryPin");

            assertThat(newToken).isNotEqualTo(oldToken);
            assertThat(viewStatus(id, oldToken)).as(state).isNotEqualTo(200);
            assertThat(viewStatus(id, newToken)).as(state).isEqualTo(200);
            assertThat(auditCount(id)).isEqualTo(1);
        }
    }

    @Test
    void blockedStatesReturnTheSameForbiddenWithNoWrite() throws Exception {
        String expected = null;
        for (String state : List.of("PAID", "DISPATCHED", "RELEASABLE", "PAID_OUT", "REFUNDED", "EXPIRED",
                "CANCELLED")) {
            UUID id = insertOrder(state, "tok-" + state);
            String before = hash(id);
            MvcResult result = recover(id.toString(), phoneBody(PHONE));
            assertThat(result.getResponse().getStatus()).as(state).isEqualTo(403);
            String body = result.getResponse().getContentAsString();
            if (expected == null) {
                expected = body;
            }
            assertThat(body).as(state).isEqualTo(expected);
            assertThat(hash(id)).as(state).isEqualTo(before);
            assertThat(auditCount(id)).as(state).isZero();
        }
        assertThat(expected).contains("FORBIDDEN");
    }

    @Test
    void unknownOrderAndWrongPhoneGiveTheSameForbidden() throws Exception {
        UUID id = insertOrder("CREATED", "tok-wrong");
        String before = hash(id);

        MvcResult wrongPhone = recover(id.toString(), phoneBody("08099999999"));
        MvcResult unknown = recover(UUID.randomUUID().toString(), phoneBody(PHONE));
        MvcResult malformedId = recover("not-a-uuid", phoneBody(PHONE));

        assertThat(wrongPhone.getResponse().getStatus()).isEqualTo(403);
        assertThat(unknown.getResponse().getStatus()).isEqualTo(403);
        assertThat(malformedId.getResponse().getStatus()).isEqualTo(403);
        String body = wrongPhone.getResponse().getContentAsString();
        assertThat(unknown.getResponse().getContentAsString()).isEqualTo(body);
        assertThat(malformedId.getResponse().getContentAsString()).isEqualTo(body);
        assertThat(hash(id)).isEqualTo(before);
        assertThat(auditCount(id)).isZero();
    }

    @Test
    void badBodyGivesValidationError() throws Exception {
        UUID id = insertOrder("CREATED", "tok-bad");
        String before = hash(id);
        for (String body : List.of("{}", "[]", "\"x\"", "{\"buyerPhone\":123}", "{\"buyerPhone\":\"abc\"}",
                "{\"buyerPhone\":\"\"}")) {
            assertThat(recover(id.toString(), body).getResponse().getStatus()).as(body).isEqualTo(400);
        }
        mvc.perform(post("/api/v1/orders/{id}/recover-token", id)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(recover(id.toString(), "{bad json").getResponse().getStatus()).isEqualTo(400);
        assertThat(hash(id)).isEqualTo(before);
        assertThat(auditCount(id)).isZero();
    }

    @Test
    void concurrentRecoveriesLeaveExactlyOneValidToken() throws Exception {
        UUID id = insertOrder("CREATED", "tok-race");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Callable<MvcResult> call = () -> {
                start.await();
                return recover(id.toString(), phoneBody(PHONE));
            };
            Future<MvcResult> a = pool.submit(call);
            Future<MvcResult> b = pool.submit(call);
            start.countDown();
            String tokenA = JSON.readTree(a.get().getResponse().getContentAsString()).get("accessToken").asText();
            String tokenB = JSON.readTree(b.get().getResponse().getContentAsString()).get("accessToken").asText();

            assertThat(tokenA).isNotEqualTo(tokenB);
            int okA = viewStatus(id, tokenA);
            int okB = viewStatus(id, tokenB);
            assertThat(List.of(okA, okB)).containsOnlyOnce(200);
            assertThat(viewStatus(id, "tok-race")).isNotEqualTo(200);
            assertThat(auditCount(id)).isEqualTo(2);
        } finally {
            pool.shutdownNow();
        }
    }
}
