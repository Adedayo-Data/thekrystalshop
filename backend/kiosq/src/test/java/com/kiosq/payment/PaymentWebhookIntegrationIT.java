package com.kiosq.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kiosq.order.service.TokenService;
import com.kiosq.payment.client.StubFlutterwaveClient;
import com.kiosq.payment.client.VerifyResult;
import com.kiosq.payment.service.ConfirmOutcome;
import com.kiosq.payment.service.PaymentConfirmationService;
import com.kiosq.support.AbstractPostgresIT;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Payment confirmation and webhook tests through MockMvc against the real beans and the stub Flutterwave client.
 * Needs Docker (Testcontainers). Not executed in an environment without Docker.
 *
 * <p>Validates: Requirements 6.6, 6.8, 6.10, 7.2, 7.4, 7.5, 7.6, 7.9, 7.10, 7.11
 */
@AutoConfigureMockMvc
class PaymentWebhookIntegrationIT extends AbstractPostgresIT {

    private static final String WEBHOOK_PATH = "/api/v1/webhooks/flutterwave";
    private static final String SIGNATURE = "test-webhook-hash";
    private static final long TOTAL = 150_000L;

    @Autowired MockMvc mvc;
    @Autowired StubFlutterwaveClient flutterwave;
    @Autowired TokenService tokenService;
    @Autowired PaymentConfirmationService confirmationService;

    private UUID sellerId;
    private UUID productId;

    @BeforeEach
    void setUp() {
        flutterwave.reset();
        sellerId = UUID.randomUUID();
        jdbc().update("INSERT INTO sellers (id, email, password_hash, display_name) VALUES (?, ?, 'h', 'Seller')",
                sellerId, sellerId + "@example.com");
        productId = UUID.randomUUID();
        jdbc().update("INSERT INTO products (id, seller_id, name, asking_price_kobo, floor_price_kobo) "
                + "VALUES (?, ?, 'Item', 200000, 100000)", productId, sellerId);
    }

    @AfterEach
    void resetStub() {
        flutterwave.reset();
    }

    // ---- helpers ----

    private JdbcTemplate jdbc() {
        return new JdbcTemplate(dataSource);
    }

    private long count(String sql, Object... args) {
        Long n = jdbc().queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    private String insertOrder(UUID id, String state, String reference, String token) {
        jdbc().update("INSERT INTO orders (id, product_id, seller_id, state, item_price_kobo, buyer_fee_kobo, "
                + "seller_fee_kobo, total_kobo, buyer_name, buyer_phone, delivery_address, access_token_hash, "
                + "expires_at, payment_reference) VALUES (?, ?, ?, ?, ?, 0, 0, ?, 'Buyer', '08031234567', 'Lagos', "
                + "?, ?, ?)",
                id, productId, sellerId, state, TOTAL, TOTAL, tokenService.hash(token),
                Timestamp.from(Instant.parse("2030-01-01T00:00:00Z")), reference);
        return reference;
    }

    private String state(UUID id) {
        return jdbc().queryForObject("SELECT state FROM orders WHERE id = ?", String.class, id);
    }

    private long auditCount(String action) {
        return count("SELECT count(*) FROM audit_entries WHERE action = ?", action);
    }

    private VerifyResult good(String reference) {
        return new VerifyResult("successful", TOTAL, "NGN", reference);
    }

    private static String chargeBody(String reference) {
        return "{\"event\":\"charge.completed\",\"data\":{\"tx_ref\":\"" + reference + "\",\"status\":\"successful\"}}";
    }

    private MockHttpServletRequestBuilder webhook(String body) {
        return post(WEBHOOK_PATH).header("verif-hash", SIGNATURE).contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    // ---- order page ----

    @Test
    void orderPageTriggersVerificationAndMovesToPaid() throws Exception {
        UUID id = UUID.randomUUID();
        String ref = insertOrder(id, "CREATED", "KQ-" + id, "tok-page");
        flutterwave.respondWith(ref, good(ref));

        mvc.perform(get("/api/v1/orders/{id}", id).header(TokenService.HEADER, "tok-page"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PAID"))
                .andExpect(jsonPath("$.deliveryPin").isString());

        assertThat(flutterwave.verifyCalls()).containsExactly(ref);
        assertThat(state(id)).isEqualTo("PAID");
        assertThat(count("SELECT count(*) FROM ledger_entries WHERE order_id = ?", id)).isEqualTo(1);
    }

    @Test
    void orderPageLeavesOrderUnchangedWhenVerificationIsUnavailable() throws Exception {
        UUID id = UUID.randomUUID();
        String ref = insertOrder(id, "CREATED", "KQ-" + id, "tok-unavail");
        flutterwave.failWith(ref);

        mvc.perform(get("/api/v1/orders/{id}", id).header(TokenService.HEADER, "tok-unavail"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("CREATED"))
                .andExpect(jsonPath("$.paymentCheck").value("UNKNOWN"));

        assertThat(state(id)).isEqualTo("CREATED");
        assertThat(count("SELECT count(*) FROM ledger_entries")).isZero();
    }

    @Test
    void orderPageShowsAnUnpaidOrderWhenFlutterwaveHasNoPaymentForIt() throws Exception {
        UUID id = UUID.randomUUID();
        String ref = insertOrder(id, "CREATED", "KQ-" + id, "tok-unpaid");
        flutterwave.respondNotFound(ref);
        mvc.perform(get("/api/v1/orders/{id}", id).header(TokenService.HEADER, "tok-unpaid"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("CREATED"))
                .andExpect(jsonPath("$.paymentCheck").value("NOT_PAID"))
                .andExpect(jsonPath("$.deliveryPin").doesNotExist());
        assertThat(state(id)).isEqualTo("CREATED");
        assertThat(count("SELECT count(*) FROM ledger_entries")).isZero();
    }

    @Test
    void orderPageLeavesOrderUnchangedWhenVerificationTimesOut() throws Exception {
        // The real client turns a timeout into PaymentVerificationException; the stub failure models the same result.
        UUID id = UUID.randomUUID();
        String ref = insertOrder(id, "CREATED", "KQ-" + id, "tok-timeout");
        flutterwave.failWith(ref);

        mvc.perform(get("/api/v1/orders/{id}", id).header(TokenService.HEADER, "tok-timeout"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentCheck").value("UNKNOWN"));

        assertThat(state(id)).isEqualTo("CREATED");
        assertThat(count("SELECT count(*) FROM orders WHERE pin_ciphertext IS NOT NULL")).isZero();
    }

    @Test
    void referenceBelongingToAnotherOrderIsReportedInUseAndChangesNothing() {
        UUID orderA = UUID.randomUUID();
        UUID orderB = UUID.randomUUID();
        String refA = insertOrder(orderA, "CREATED", "KQ-" + orderA, "tok-a");
        insertOrder(orderB, "CREATED", "KQ-" + orderB, "tok-b");
        flutterwave.respondWith(refA, good(refA));

        ConfirmOutcome outcome = confirmationService.confirmForOrder(
                orderB, refA, PaymentConfirmationService.Source.ORDER_PAGE);

        assertThat(outcome).isInstanceOf(ConfirmOutcome.ReferenceInUse.class);
        assertThat(state(orderA)).isEqualTo("CREATED");
        assertThat(state(orderB)).isEqualTo("CREATED");
        assertThat(flutterwave.verifyCalls()).isEmpty();
    }

    // ---- webhook ----

    @Test
    void duplicateWebhookGivesOnePaidTransitionOnePinAndOneLedgerRow() throws Exception {
        UUID id = UUID.randomUUID();
        String ref = insertOrder(id, "CREATED", "KQ-" + id, "tok-dup");
        flutterwave.respondWith(ref, good(ref));

        mvc.perform(webhook(chargeBody(ref))).andExpect(status().isOk());
        byte[] pinAfterFirst = jdbc().queryForObject("SELECT pin_ciphertext FROM orders WHERE id = ?",
                byte[].class, id);
        mvc.perform(webhook(chargeBody(ref))).andExpect(status().isOk());

        assertThat(state(id)).isEqualTo("PAID");
        assertThat(count("SELECT count(*) FROM ledger_entries WHERE order_id = ?", id)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM audit_entries WHERE order_id = ? AND to_state = 'PAID'", id))
                .isEqualTo(1);
        assertThat(jdbc().queryForObject("SELECT pin_ciphertext FROM orders WHERE id = ?", byte[].class, id))
                .isEqualTo(pinAfterFirst);
    }

    @Test
    void unknownReferenceGivesOkAndOneAuditRowAfterTwoDeliveries() throws Exception {
        String body = chargeBody("KQ-does-not-exist");

        mvc.perform(webhook(body)).andExpect(status().isOk());
        mvc.perform(webhook(body)).andExpect(status().isOk());

        assertThat(auditCount("WEBHOOK_UNKNOWN_REFERENCE")).isEqualTo(1);
        assertThat(flutterwave.verifyCalls()).isEmpty();
        assertThat(count("SELECT count(*) FROM ledger_entries")).isZero();
    }

    @Test
    void nonChargeEventGivesOkAndDoesNotVerify() throws Exception {
        UUID id = UUID.randomUUID();
        String ref = insertOrder(id, "CREATED", "KQ-" + id, "tok-nc");
        flutterwave.respondWith(ref, good(ref));
        String body = "{\"event\":\"transfer.completed\",\"data\":{\"tx_ref\":\"" + ref
                + "\",\"status\":\"successful\"}}";

        mvc.perform(webhook(body)).andExpect(status().isOk());

        assertThat(flutterwave.verifyCalls()).isEmpty();
        assertThat(state(id)).isEqualTo("CREATED");
    }

    @Test
    void invalidJsonGivesBadRequestInErrorShape() throws Exception {
        mvc.perform(webhook("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").isString());

        assertThat(flutterwave.verifyCalls()).isEmpty();
    }

    @Test
    void webhookWithoutReferenceGivesBadRequest() throws Exception {
        mvc.perform(webhook("{\"event\":\"charge.completed\",\"data\":{\"status\":\"successful\"}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void verifiedPaymentForExpiredOrderIsFlaggedOnceAndStateUnchanged() throws Exception {
        UUID id = UUID.randomUUID();
        String ref = insertOrder(id, "EXPIRED", "KQ-" + id, "tok-exp");
        flutterwave.respondWith(ref, good(ref));

        mvc.perform(webhook(chargeBody(ref))).andExpect(status().isOk());
        mvc.perform(webhook(chargeBody(ref))).andExpect(status().isOk());

        assertThat(state(id)).isEqualTo("EXPIRED");
        assertThat(auditCount(PaymentConfirmationService.ACTION_PAYMENT_FLAGGED)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM ledger_entries")).isZero();
    }

    @Test
    void verifyFailureGives503WithAuditRowAndOrderUnchanged() throws Exception {
        UUID id = UUID.randomUUID();
        String ref = insertOrder(id, "CREATED", "KQ-" + id, "tok-503");
        flutterwave.failWith(ref);

        mvc.perform(webhook(chargeBody(ref)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PAYMENT_VERIFICATION_UNAVAILABLE"));

        assertThat(state(id)).isEqualTo("CREATED");
        assertThat(auditCount("WEBHOOK_VERIFICATION_FAILED")).isEqualTo(1);
    }

    @Test
    void invalidSignatureGives401WithoutVerifying() throws Exception {
        UUID id = UUID.randomUUID();
        String ref = insertOrder(id, "CREATED", "KQ-" + id, "tok-sig");
        flutterwave.respondWith(ref, good(ref));

        mvc.perform(post(WEBHOOK_PATH).header("verif-hash", "wrong").contentType(MediaType.APPLICATION_JSON)
                .content(chargeBody(ref)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        assertThat(flutterwave.verifyCalls()).isEmpty();
        assertThat(state(id)).isEqualTo("CREATED");
    }
}
