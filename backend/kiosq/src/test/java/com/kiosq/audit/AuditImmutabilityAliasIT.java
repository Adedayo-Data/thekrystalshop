package com.kiosq.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.kiosq.audit.repository.AuditEntryRepository;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.common.FeeProperties;
import com.kiosq.audit.service.AuditService;
import com.kiosq.order.dto.CreateOrderRequest;
import com.kiosq.order.entity.Order;
import com.kiosq.order.repository.OrderRepository;
import com.kiosq.order.service.OrderService;
import com.kiosq.order.service.TokenService;
import com.kiosq.product.repository.ProductRepository;
import com.kiosq.support.AbstractPostgresIT;
import java.lang.reflect.Proxy;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Database tests: audit immutability and the alias-collision guard. Needs Docker (Testcontainers).
 *
 * <p>Validates: Requirements 1.11, 3.8, 7.5, 7.6, 16.17, 17.17
 */
class AuditImmutabilityAliasIT extends AbstractPostgresIT {

    @Autowired AuditEntryRepository auditRepository;
    @Autowired ProductRepository productRepository;
    @Autowired OrderRepository orderRepository;
    @Autowired AuditService auditService;
    @Autowired TokenService tokenService;
    @Autowired FeeProperties feeProperties;

    private JdbcTemplate jdbc() {
        return new JdbcTemplate(dataSource);
    }

    private long count(String sql, Object... args) {
        Long n = jdbc().queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    private UUID insertSeller() {
        UUID id = UUID.randomUUID();
        jdbc().update("INSERT INTO sellers (id, email, password_hash, display_name) VALUES (?, ?, 'h', 'Seller')",
                id, id + "@example.com");
        return id;
    }

    private UUID insertProduct(UUID sellerId) {
        UUID id = UUID.randomUUID();
        jdbc().update("INSERT INTO products (id, seller_id, name, asking_price_kobo, floor_price_kobo) "
                + "VALUES (?, ?, 'Item', 500000, 300000)", id, sellerId);
        return id;
    }

    private UUID insertOrder(UUID id, UUID productId, UUID sellerId) {
        jdbc().update("INSERT INTO orders (id, product_id, seller_id, state, item_price_kobo, buyer_fee_kobo, "
                + "seller_fee_kobo, total_kobo, buyer_name, buyer_phone, delivery_address, access_token_hash, "
                + "expires_at) VALUES (?, ?, ?, 'CREATED', 1000, 0, 0, 1000, 'Buyer', '08000000000', 'Lagos', ?, ?)",
                id, productId, sellerId, "a".repeat(64), Timestamp.from(Instant.parse("2030-01-01T00:00:00Z")));
        return id;
    }

    // Feature: order-lifecycle-escrow, Property 32: Audit entries are immutable
    @Test
    void generatedAuditRowsCannotBeUpdatedOrDeleted() {
        UUID sellerId = insertSeller();
        UUID productId = insertProduct(sellerId);
        UUID orderId = insertOrder(UUID.randomUUID(), productId, sellerId);

        Random random = new Random(32);
        String[] actions = {"ORDER_CREATED", "TRANSITION", "WEBHOOK_UNKNOWN_REFERENCE", "PIN_FAILED", "NOTE"};
        int rows = 150;
        for (int i = 0; i < rows; i++) {
            auditRepository.insert(random.nextBoolean() ? orderId : null, actions[random.nextInt(actions.length)],
                    "SYSTEM", "gen-" + i, null, null, null, "{\"n\":" + random.nextInt(1000) + "}");
        }
        assertThat(count("SELECT count(*) FROM audit_entries")).isGreaterThanOrEqualTo(100);
        List<Map<String, Object>> before = jdbc().queryForList("SELECT * FROM audit_entries ORDER BY id");

        List<Long> ids = jdbc().queryForList("SELECT id FROM audit_entries", Long.class);
        for (Long id : ids) {
            org.junit.jupiter.api.Assertions.assertThrows(DataAccessException.class,
                    () -> jdbc().update("UPDATE audit_entries SET action = 'TAMPERED' WHERE id = ?", id));
            org.junit.jupiter.api.Assertions.assertThrows(DataAccessException.class,
                    () -> jdbc().update("DELETE FROM audit_entries WHERE id = ?", id));
        }

        assertThat(jdbc().queryForList("SELECT * FROM audit_entries ORDER BY id")).isEqualTo(before);
    }

    // Feature: order-lifecycle-escrow, Property 32: Audit entries are immutable (write-once key)
    @Test
    void insertOnceWithSameKeyGivesExactlyOneRow() {
        Random random = new Random(33);
        for (int trial = 0; trial < 25; trial++) {
            String key = "once-" + trial;
            int n = 2 + random.nextInt(9);
            int written = 0;
            for (int i = 0; i < n; i++) {
                written += auditRepository.insertOnce(null, "WEBHOOK_UNKNOWN_REFERENCE", "SYSTEM", null, null,
                        null, null, "{\"attempt\":" + i + "}", key);
            }
            assertThat(written).isEqualTo(1);
            assertThat(count("SELECT count(*) FROM audit_entries WHERE dedupe_key = ?", key)).isEqualTo(1);
        }
    }

    // Requirement 17.17: second order with the same first 12 hex characters is refused.
    @Test
    void aliasCollisionGivesInternalErrorAndNoSecondRow() {
        UUID sellerId = insertSeller();
        UUID productId = insertProduct(sellerId);
        UUID first = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-111111111111");
        UUID second = UUID.fromString("aaaaaaaa-bbbb-4ccc-9eee-222222222222"); // same first 12 hex: aaaaaaaabbbb
        insertOrder(first, productId, sellerId);

        // Wrap the repository so the service's randomly generated id is replaced by the colliding id.
        OrderRepository forcing = (OrderRepository) Proxy.newProxyInstance(
                OrderRepository.class.getClassLoader(), new Class<?>[] {OrderRepository.class}, (proxy, method, args) -> {
                    if (method.getName().equals("saveAndFlush") && args[0] instanceof Order o) {
                        ReflectionTestUtils.setField(o, "id", second);
                    }
                    try {
                        return method.invoke(orderRepository, args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        OrderService service = new OrderService(productRepository, forcing, auditService, tokenService,
                feeProperties, Clock.systemUTC());

        ApiException ex = org.junit.jupiter.api.Assertions.assertThrows(ApiException.class,
                () -> service.create(new CreateOrderRequest(productId, "Buyer", "08031234567", "Lagos")));

        assertThat(ex.getCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
        assertThat(count("SELECT count(*) FROM orders")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM orders WHERE id = ?", second)).isZero();
    }
}
