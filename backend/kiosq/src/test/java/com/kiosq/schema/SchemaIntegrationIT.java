package com.kiosq.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.kiosq.support.AbstractPostgresIT;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.exception.FlywayValidateException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Schema integration tests for V1__order_lifecycle_escrow.sql against real PostgreSQL.
 *
 * <p>Requires Docker (Testcontainers). Named *IT, so it is not part of the plain unit test run unless
 * the failsafe/surefire configuration includes it.
 *
 * <p>Validates: Requirements 1.1, 1.2, 1.3, 1.4, 1.7, 1.9, 1.10, 1.11, 1.12
 */
class SchemaIntegrationIT extends AbstractPostgresIT {

    /** V1 created seven tables. V3 added product_events and V6 added the two email campaign tables. */
    private static final List<String> EXPECTED_TABLES = List.of(
            "admins", "audit_entries", "disputes", "email_campaign_recipients", "email_campaigns",
            "ledger_entries", "login_codes", "orders", "product_events", "products", "refresh_tokens",
            "sellers");

    private JdbcTemplate jdbc() {
        return new JdbcTemplate(dataSource);
    }

    // ---------- helpers ----------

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

    private UUID insertProduct(UUID sellerId, long asking, long floor) {
        UUID id = UUID.randomUUID();
        jdbc().update("INSERT INTO products (id, seller_id, name, asking_price_kobo, floor_price_kobo) "
                + "VALUES (?, ?, 'Item', ?, ?)", id, sellerId, asking, floor);
        return id;
    }

    private void insertOrder(UUID id, UUID productId, UUID sellerId, String state, String paymentReference,
            long item, long buyerFee, long sellerFee, long total, int failedPinAttempts) {
        jdbc().update("INSERT INTO orders (id, product_id, seller_id, state, item_price_kobo, buyer_fee_kobo, "
                + "seller_fee_kobo, total_kobo, buyer_name, buyer_phone, delivery_address, access_token_hash, "
                + "payment_reference, failed_pin_attempts, expires_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'Buyer', '08000000000', 'Lagos', ?, ?, ?, ?)",
                id, productId, sellerId, state, item, buyerFee, sellerFee, total,
                "a".repeat(64), paymentReference, failedPinAttempts,
                Timestamp.from(Instant.parse("2030-01-01T00:00:00Z")));
    }

    private UUID insertValidOrder(UUID productId, UUID sellerId, String paymentReference) {
        UUID id = UUID.randomUUID();
        String state = paymentReference == null ? "CREATED" : "PAID";
        insertOrder(id, productId, sellerId, state, paymentReference, 1000, 0, 0, 1000, 0);
        return id;
    }

    private UUID newOrder() {
        UUID sellerId = insertSeller();
        UUID productId = insertProduct(sellerId, 5000, 3000);
        return insertValidOrder(productId, sellerId, null);
    }

    private long count(String table) {
        Long n = jdbc().queryForObject("SELECT count(*) FROM " + table, Long.class);
        return n == null ? 0 : n;
    }

    // ---------- 1.1 / 1.2: migration and tables ----------

    @Test
    void migrationsCreatedExactlyTheExpectedTables() {
        List<String> tables = jdbc().queryForList(
                "SELECT table_name FROM information_schema.tables "
                        + "WHERE table_schema = current_schema() AND table_type = 'BASE TABLE' "
                        + "AND table_name <> 'flyway_schema_history' ORDER BY table_name",
                String.class);
        assertThat(tables).containsExactlyElementsOf(EXPECTED_TABLES);

        Map<String, Object> v1 = jdbc().queryForMap(
                "SELECT version, success FROM flyway_schema_history WHERE version = '1'");
        assertThat(v1.get("success")).isEqualTo(true);
    }

    @Test
    void sellersHasNoRoleColumn() {
        List<String> columns = jdbc().queryForList(
                "SELECT column_name FROM information_schema.columns "
                        + "WHERE table_schema = current_schema() AND table_name = 'sellers'",
                String.class);
        assertThat(columns).isNotEmpty().doesNotContain("role").noneMatch(c -> c.contains("role"));
    }

    // ---------- 1.3 / 1.4 / 1.7: constraints ----------

    @Test
    void negativeMoneyIsRejectedAndLeavesRowsUnchanged() {
        UUID sellerId = insertSeller();
        UUID productId = insertProduct(sellerId, 5000, 3000);
        UUID orderId = insertValidOrder(productId, sellerId, null);

        assertThrows(DataIntegrityViolationException.class, () -> insertProduct(sellerId, -1, -1));
        assertThrows(DataIntegrityViolationException.class, () -> insertProduct(sellerId, 100, -5));
        assertThrows(DataIntegrityViolationException.class,
                () -> insertOrder(UUID.randomUUID(), productId, sellerId, "CREATED", null, -100, 0, 0, -100, 0));
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc().update("UPDATE orders SET buyer_fee_kobo = -1, total_kobo = 999 WHERE id = ?", orderId));

        assertThat(count("products")).isEqualTo(1);
        assertThat(count("orders")).isEqualTo(1);
        Map<String, Object> row = jdbc().queryForMap(
                "SELECT item_price_kobo, buyer_fee_kobo, total_kobo FROM orders WHERE id = ?", orderId);
        assertThat(row.get("item_price_kobo")).isEqualTo(1000L);
        assertThat(row.get("buyer_fee_kobo")).isEqualTo(0L);
        assertThat(row.get("total_kobo")).isEqualTo(1000L);
    }

    @Test
    void floorAboveAskingIsRejectedAndLeavesProductUnchanged() {
        UUID sellerId = insertSeller();
        UUID productId = insertProduct(sellerId, 5000, 3000);

        assertThrows(DataIntegrityViolationException.class, () -> insertProduct(sellerId, 1000, 1001));
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc().update("UPDATE products SET floor_price_kobo = 5001 WHERE id = ?", productId));

        assertThat(count("products")).isEqualTo(1);
        Map<String, Object> row = jdbc().queryForMap(
                "SELECT asking_price_kobo, floor_price_kobo FROM products WHERE id = ?", productId);
        assertThat(row.get("asking_price_kobo")).isEqualTo(5000L);
        assertThat(row.get("floor_price_kobo")).isEqualTo(3000L);
    }

    @Test
    void failedPinAttemptsOutsideZeroToFiveIsRejected() {
        UUID sellerId = insertSeller();
        UUID productId = insertProduct(sellerId, 5000, 3000);
        UUID orderId = insertValidOrder(productId, sellerId, null);

        for (int bad : new int[] {-1, 6, 100}) {
            assertThrows(DataIntegrityViolationException.class,
                    () -> jdbc().update("UPDATE orders SET failed_pin_attempts = ? WHERE id = ?", bad, orderId));
            assertThrows(DataIntegrityViolationException.class,
                    () -> insertOrder(UUID.randomUUID(), productId, sellerId, "CREATED", null, 1000, 0, 0, 1000, bad));
        }
        // boundaries 0 and 5 are accepted
        jdbc().update("UPDATE orders SET failed_pin_attempts = 5 WHERE id = ?", orderId);
        jdbc().update("UPDATE orders SET failed_pin_attempts = 0 WHERE id = ?", orderId);

        assertThat(count("orders")).isEqualTo(1);
        Integer attempts = jdbc().queryForObject(
                "SELECT failed_pin_attempts FROM orders WHERE id = ?", Integer.class, orderId);
        assertThat(attempts).isEqualTo(0);
    }

    @Test
    void duplicatePaymentReferenceIsRejectedAndOldRowUnchanged() {
        UUID sellerId = insertSeller();
        UUID productId = insertProduct(sellerId, 5000, 3000);
        UUID first = insertValidOrder(productId, sellerId, "ref-dup-1");

        assertThrows(DataIntegrityViolationException.class,
                () -> insertValidOrder(productId, sellerId, "ref-dup-1"));

        assertThat(count("orders")).isEqualTo(1);
        Map<String, Object> row = jdbc().queryForMap(
                "SELECT payment_reference, state, total_kobo FROM orders WHERE id = ?", first);
        assertThat(row.get("payment_reference")).isEqualTo("ref-dup-1");
        assertThat(row.get("state")).isEqualTo("PAID");
        assertThat(row.get("total_kobo")).isEqualTo(1000L);
    }

    @Test
    void duplicateLedgerKeyIsRejectedAndOldRowUnchanged() {
        UUID orderId = newOrder();
        String key = orderId + ":PAYMENT_RECEIVED";
        jdbc().update("INSERT INTO ledger_entries (order_id, entry_type, amount_kobo, idempotency_key) "
                + "VALUES (?, 'PAYMENT_RECEIVED', 1000, ?)", orderId, key);

        // same idempotency key, different amount
        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc().update("INSERT INTO ledger_entries (order_id, entry_type, amount_kobo, idempotency_key) "
                        + "VALUES (?, 'PAYMENT_RECEIVED', 2000, ?)", orderId, key));

        assertThat(count("ledger_entries")).isEqualTo(1);
        Long amount = jdbc().queryForObject(
                "SELECT amount_kobo FROM ledger_entries WHERE idempotency_key = ?", Long.class, key);
        assertThat(amount).isEqualTo(1000L);
    }

    // ---------- 1.9 / 1.10: append-only ----------

    @Test
    void ledgerUpdateDeleteAndTruncateRaiseErrors() {
        UUID orderId = newOrder();
        jdbc().update("INSERT INTO ledger_entries (order_id, entry_type, amount_kobo, idempotency_key) "
                + "VALUES (?, 'PAYMENT_RECEIVED', 1000, ?)", orderId, orderId + ":PAYMENT_RECEIVED");

        assertThrows(DataAccessException.class, () -> jdbc().update("UPDATE ledger_entries SET amount_kobo = 1"));
        assertThrows(DataAccessException.class, () -> jdbc().update("DELETE FROM ledger_entries"));
        assertThrows(DataAccessException.class, () -> jdbc().execute("TRUNCATE TABLE ledger_entries"));

        assertThat(count("ledger_entries")).isEqualTo(1);
        Long amount = jdbc().queryForObject("SELECT amount_kobo FROM ledger_entries", Long.class);
        assertThat(amount).isEqualTo(1000L);
    }

    @Test
    void auditUpdateDeleteAndTruncateRaiseErrors() {
        UUID orderId = newOrder();
        jdbc().update("INSERT INTO audit_entries (order_id, action, actor_type) VALUES (?, 'ORDER_CREATED', 'SYSTEM')",
                orderId);

        assertThrows(DataAccessException.class, () -> jdbc().update("UPDATE audit_entries SET action = 'X'"));
        assertThrows(DataAccessException.class, () -> jdbc().update("DELETE FROM audit_entries"));
        assertThrows(DataAccessException.class, () -> jdbc().execute("TRUNCATE TABLE audit_entries"));

        assertThat(count("audit_entries")).isEqualTo(1);
        String action = jdbc().queryForObject("SELECT action FROM audit_entries", String.class);
        assertThat(action).isEqualTo("ORDER_CREATED");
    }

    // ---------- 1.11: admin identity foreign key ----------

    @Test
    void auditRowWithUnknownAdminIdIsRejected() {
        UUID orderId = newOrder();
        UUID unknownAdmin = UUID.randomUUID();

        assertThrows(DataIntegrityViolationException.class,
                () -> jdbc().update("INSERT INTO audit_entries (order_id, action, actor_type, admin_id) "
                        + "VALUES (?, 'MARK_PAID_OUT', 'ADMIN', ?)", orderId, unknownAdmin));
        assertThat(count("audit_entries")).isZero();

        // a real admin is accepted
        UUID adminId = insertAdmin();
        jdbc().update("INSERT INTO audit_entries (order_id, action, actor_type, admin_id) "
                + "VALUES (?, 'MARK_PAID_OUT', 'ADMIN', ?)", orderId, adminId);
        assertThat(count("audit_entries")).isEqualTo(1);
    }

    // ---------- 1.12: applied migrations are immutable ----------

    @Test
    void changingAnAppliedMigrationFailsFlywayValidation(@TempDir Path tempDir) throws IOException {
        Path source = Path.of("src/main/resources/db/migration/V1__order_lifecycle_escrow.sql");
        Path copy = tempDir.resolve("V1__order_lifecycle_escrow.sql");
        Files.copy(source, copy, StandardCopyOption.REPLACE_EXISTING);

        String schema = "flyway_validation_" + UUID.randomUUID().toString().replace("-", "");
        Flyway flyway = Flyway.configure()
                .dataSource(dataSource)
                .schemas(schema)
                .locations("filesystem:" + tempDir.toAbsolutePath())
                .load();
        try {
            flyway.migrate();
            flyway.validate(); // unchanged file validates

            Files.writeString(copy, "\n-- edited after being applied\n", StandardOpenOption.APPEND);

            FlywayValidateException ex = assertThrows(FlywayValidateException.class, flyway::validate);
            assertThat(ex.getMessage()).containsIgnoringCase("checksum");
        } finally {
            jdbc().execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }
}
