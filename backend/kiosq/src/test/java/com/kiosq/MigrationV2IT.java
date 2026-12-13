package com.kiosq;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Checks V2__mvp_auth_catalog.sql against data written under V1. Uses its own PostgreSQL
 * container and rebuilds the public schema before each test, so it never touches the shared
 * container used by {@code AbstractPostgresIT}. Plain JUnit, no Spring context.
 */
class MigrationV2IT {

    private static final String BCRYPT = "$2a$10$abcdefghijklmnopqrstuuABCDEFGHIJKLMNOPQRSTUVWXYZ01234";

    private static PostgreSQLContainer<?> container;

    @BeforeAll
    static void startContainer() {
        container = new PostgreSQLContainer<>("postgres:16-alpine")
                .withDatabaseName("kiosq_migration")
                .withUsername("kiosq")
                .withPassword("kiosq");
        container.start();
    }

    @AfterAll
    static void stopContainer() {
        if (container != null) {
            container.stop();
        }
    }

    @BeforeEach
    void resetSchema() throws SQLException {
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute("DROP SCHEMA public CASCADE");
            s.execute("CREATE SCHEMA public");
        }
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(container.getJdbcUrl(), container.getUsername(), container.getPassword());
    }

    private static Flyway flyway(String location) {
        return Flyway.configure()
                .dataSource(container.getJdbcUrl(), container.getUsername(), container.getPassword())
                .locations(location)
                .load();
    }

    private static Flyway flywayTo(String version) {
        return Flyway.configure()
                .dataSource(container.getJdbcUrl(), container.getUsername(), container.getPassword())
                .locations("classpath:db/migration")
                .target(version)
                .load();
    }

    private static void exec(String sql) throws SQLException {
        try (Connection c = connect(); Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    private static String query(String sql) throws SQLException {
        try (Connection c = connect(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    private static void insertV1Seller(String email, String displayName) throws SQLException {
        exec("INSERT INTO sellers (id, email, password_hash, display_name) VALUES ('" + UUID.randomUUID()
                + "', '" + email + "', '" + BCRYPT + "', '" + displayName + "')");
    }

    /** V1, two legacy sellers, then V2. */
    private static String migrateWithLegacySellers() throws SQLException {
        flywayTo("1").migrate();
        insertV1Seller("Amaka@Example.com", "Amaka Fabrics");
        insertV1Seller("blank@example.com", "   ");
        String checksumBefore = query("SELECT checksum FROM flyway_schema_history WHERE version = '1'");
        flyway("classpath:db/migration").migrate();
        return checksumBefore;
    }

    private static void insertSeller(String email, String phone) throws SQLException {
        exec("INSERT INTO sellers (id, email, password_hash, display_name, store_name, whatsapp_phone) VALUES ('"
                + UUID.randomUUID() + "', '" + email + "', '" + BCRYPT + "', 'D', 'S', "
                + (phone == null ? "NULL" : "'" + phone + "'") + ")");
    }

    private static void assertSqlState(String expected, String sql) {
        SQLException e = assertThrows(SQLException.class, () -> exec(sql));
        assertEquals(expected, e.getSQLState());
    }

    @Test
    void backfillsStoreNameLeavesPhoneNullAndKeepsV1Checksum() throws SQLException {
        String checksumBefore = migrateWithLegacySellers();

        assertEquals("Amaka Fabrics", query("SELECT store_name FROM sellers WHERE email = 'Amaka@Example.com'"));
        assertEquals("Store", query("SELECT store_name FROM sellers WHERE email = 'blank@example.com'"));
        assertEquals("0", query("SELECT count(*) FROM sellers WHERE whatsapp_phone IS NOT NULL"));
        assertEquals("NO", query("SELECT is_nullable FROM information_schema.columns "
                + "WHERE table_name = 'sellers' AND column_name = 'store_name'"));
        assertEquals("YES", query("SELECT is_nullable FROM information_schema.columns "
                + "WHERE table_name = 'sellers' AND column_name = 'whatsapp_phone'"));

        assertEquals(checksumBefore, query("SELECT checksum FROM flyway_schema_history WHERE version = '1'"));
        // V1 and V2 both applied. Later migrations (V3 onward) also run here, so count only these two.
        assertEquals("2", query("SELECT count(*) FROM flyway_schema_history WHERE success AND version IN ('1', '2')"));
        assertEquals("0", query("SELECT count(*) FROM flyway_schema_history WHERE NOT success"));
        flyway("classpath:db/migration").validate();
    }

    @Test
    void enforcesLengthAndPhoneChecks() throws SQLException {
        migrateWithLegacySellers();

        assertSqlState("23502", "UPDATE sellers SET store_name = NULL WHERE email = 'blank@example.com'");
        assertSqlState("23514", "UPDATE sellers SET store_name = '' WHERE email = 'blank@example.com'");
        // VARCHAR(100) rejects an over-long value (22001) before the CHECK is evaluated.
        assertSqlState("22001", "UPDATE sellers SET store_name = '" + "x".repeat(101) + "' WHERE email = 'blank@example.com'");
        exec("UPDATE sellers SET store_name = '" + "x".repeat(100) + "' WHERE email = 'blank@example.com'");

        for (String bad : List.of("08031234567x", "0603123456", "08331234567", "+2348031234", "12345", "0803123456")) {
            assertSqlState("23514", "UPDATE sellers SET whatsapp_phone = '" + bad + "' WHERE email = 'blank@example.com'");
        }
        for (String good : List.of("08031234567", "2348031234567", "+2347012345678", "09112345678")) {
            exec("UPDATE sellers SET whatsapp_phone = '" + good + "' WHERE email = 'blank@example.com'");
        }
    }

    @Test
    void phoneUniquenessIgnoresNullsAndEmailIsCaseInsensitive() throws SQLException {
        migrateWithLegacySellers();

        insertSeller("n1@example.com", null);
        insertSeller("n2@example.com", null);
        insertSeller("p1@example.com", "08031234567");
        assertSqlState("23505", insertSql("p2@example.com", "08031234567"));

        // Same address as the legacy "Amaka@Example.com", different case.
        assertSqlState("23505", insertSql("amaka@example.com", null));
        assertSqlState("23505", insertSql("AMAKA@EXAMPLE.COM", "08099999999"));
    }

    private static String insertSql(String email, String phone) {
        return "INSERT INTO sellers (id, email, password_hash, display_name, store_name, whatsapp_phone) VALUES ('"
                + UUID.randomUUID() + "', '" + email + "', '" + BCRYPT + "', 'D', 'S', "
                + (phone == null ? "NULL" : "'" + phone + "'") + ")";
    }

    @Test
    void createsTheThreeIndexes() throws SQLException {
        migrateWithLegacySellers();

        List<String> names = new ArrayList<>();
        try (Connection c = connect();
                Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("SELECT indexname FROM pg_indexes WHERE schemaname = 'public'")) {
            while (rs.next()) {
                names.add(rs.getString(1));
            }
        }
        assertTrue(names.containsAll(List.of(
                "idx_orders_seller_state", "idx_orders_seller_created", "idx_products_seller_created",
                "uq_sellers_email_lower", "uq_sellers_whatsapp_phone")), names.toString());
        String partial = query("SELECT indexdef FROM pg_indexes WHERE indexname = 'uq_sellers_whatsapp_phone'");
        assertTrue(partial.contains("WHERE"), partial);
    }

    @Test
    void partialBankDetailsAreStillRejected() throws SQLException {
        migrateWithLegacySellers();

        assertSqlState("23514", "UPDATE sellers SET bank_name = 'GTBank' WHERE email = 'blank@example.com'");
        assertSqlState("23514", "UPDATE sellers SET bank_name = 'GTBank', account_number = '0123456789' "
                + "WHERE email = 'blank@example.com'");
        exec("UPDATE sellers SET bank_name = 'GTBank', account_number = '0123456789', account_name = 'A B' "
                + "WHERE email = 'blank@example.com'");
    }

    @Test
    void legacyInsertWithoutStoreNameGetsDisplayName() throws SQLException {
        migrateWithLegacySellers();

        exec("INSERT INTO sellers (id, email, password_hash, display_name) VALUES ('" + UUID.randomUUID()
                + "', 'legacy@example.com', '" + BCRYPT + "', '  Bola Bags ')");
        assertEquals("Bola Bags", query("SELECT store_name FROM sellers WHERE email = 'legacy@example.com'"));
        assertNull(query("SELECT whatsapp_phone FROM sellers WHERE email = 'legacy@example.com'"));

        exec("INSERT INTO sellers (id, email, password_hash, display_name) VALUES ('" + UUID.randomUUID()
                + "', 'legacy2@example.com', '" + BCRYPT + "', ' ')");
        assertEquals("Store", query("SELECT store_name FROM sellers WHERE email = 'legacy2@example.com'"));

        // A supplied store_name is kept.
        insertSeller("keep@example.com", null);
        assertEquals("S", query("SELECT store_name FROM sellers WHERE email = 'keep@example.com'"));
    }

    @Test
    void failedV2LeavesSellersWithoutNewColumns(@TempDir Path dir) throws IOException, SQLException {
        // Same V1 bytes (same checksum), and the real V2 followed by a statement that fails.
        Files.writeString(dir.resolve("V1__order_lifecycle_escrow.sql"), resource("db/migration/V1__order_lifecycle_escrow.sql"));
        Files.writeString(dir.resolve("V2__mvp_auth_catalog.sql"),
                resource("db/migration/V2__mvp_auth_catalog.sql") + "\nSELECT 1 / 0;\n");
        String location = "filesystem:" + dir.toAbsolutePath();

        Flyway.configure()
                .dataSource(container.getJdbcUrl(), container.getUsername(), container.getPassword())
                .locations(location).target("1").load().migrate();
        insertV1Seller("fail@example.com", "Fail Co");

        assertThrows(FlywayException.class, () -> flyway(location).migrate());

        assertEquals("0", query("SELECT count(*) FROM information_schema.columns WHERE table_name = 'sellers' "
                + "AND column_name IN ('store_name', 'whatsapp_phone')"));
        assertEquals("0", query("SELECT count(*) FROM pg_proc WHERE proname = 'sellers_default_store_name'"));
        assertEquals("0", query("SELECT count(*) FROM pg_indexes WHERE indexname = 'uq_sellers_email_lower'"));
        assertEquals("1", query("SELECT count(*) FROM sellers"));
        assertFalse(query("SELECT version FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1")
                .equals("2") && "t".equals(query(
                        "SELECT success FROM flyway_schema_history WHERE version = '2'")));
    }

    private static String resource(String path) throws IOException {
        try (InputStream in = MigrationV2IT.class.getClassLoader().getResourceAsStream(path)) {
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }
}
