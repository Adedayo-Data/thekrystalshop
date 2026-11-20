package com.kiosq.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.order.dto.SellerOrderDetail;
import com.kiosq.order.dto.SellerOrderSummary;
import com.kiosq.order.entity.OrderState;
import com.kiosq.order.repository.SellerOrderQueryRepository;
import com.kiosq.order.service.SellerOrderQueryService;
import com.kiosq.support.SharedPostgres;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Feature: 02-mvp-auth-catalog, Property 14: Seller order queries equal an independent oracle.
 *
 * <p><b>Validates: Requirements 9.1, 9.2, 9.3, 9.4, 10.1, 10.2, 10.3, 10.4, 10.7, 10.8, 14.3</b>
 */
class SellerOrderQueryPropertyTest {

    record Spec(OrderState state, boolean mine, int tick, long price, long fee, boolean pinLocked,
                String method, boolean hasDeadline) {
    }

    record Stored(UUID id, Spec spec, Instant createdAt) {
    }

    private static final Set<OrderState> UNPAID = EnumSet.of(OrderState.CREATED, OrderState.EXPIRED, OrderState.CANCELLED);
    private static final Instant BASE = Instant.parse("2026-01-01T00:00:00Z");

    private static final JdbcTemplate JDBC = new JdbcTemplate(new DriverManagerDataSource(
            SharedPostgres.jdbcUrl(), SharedPostgres.username(), SharedPostgres.password()));
    private static final SellerOrderQueryRepository REPO = new SellerOrderQueryRepository(JDBC);
    private static final SellerOrderQueryService SERVICE = new SellerOrderQueryService(REPO);

    @Provide
    Arbitrary<List<Spec>> specs() {
        Arbitrary<Long> price = Arbitraries.longs().between(0, 5_000_000);
        Arbitrary<Spec> spec = Arbitraries.of(OrderState.values()).flatMap(state -> price.flatMap(p ->
                Arbitraries.longs().between(0, p).flatMap(f ->
                        Arbitraries.integers().between(0, 12).flatMap(tick ->
                                Arbitraries.of(true, false).flatMap(mine ->
                                        Arbitraries.of(true, false).flatMap(locked ->
                                                Arbitraries.of("SELLER", "TRUSTED_PERSON", "COURIER", null).flatMap(m ->
                                                        Arbitraries.of(true, false).map(d ->
                                                                new Spec(state, mine, tick, p, f, locked, m, d)))))))));
        // Mostly small sets, sometimes large enough to pass the 100-order cap.
        return Arbitraries.frequencyOf(
                net.jqwik.api.Tuple.of(8, spec.list().ofMaxSize(30)),
                net.jqwik.api.Tuple.of(2, spec.list().ofMinSize(105).ofMaxSize(150)));
    }

    @Property(tries = 200)
    void queriesEqualOracle(@ForAll("specs") List<Spec> specs) {
        JDBC.update("DELETE FROM orders");
        JDBC.update("DELETE FROM products");
        JDBC.update("DELETE FROM sellers");
        UUID me = seller("me");
        UUID other = seller("other");
        UUID myProduct = product(me, "mine");
        UUID otherProduct = product(other, "theirs");

        List<Stored> stored = new ArrayList<>();
        List<Object[]> batch = new ArrayList<>();
        for (Spec s : specs) {
            UUID id = UUID.randomUUID();
            Instant created = BASE.plus(s.tick(), ChronoUnit.MINUTES);
            stored.add(new Stored(id, s, created));
            batch.add(row(id, s.mine() ? me : other, s.mine() ? myProduct : otherProduct, s, created));
        }
        JDBC.batchUpdate("""
                INSERT INTO orders (id, product_id, seller_id, state, item_price_kobo, buyer_fee_kobo,
                  seller_fee_kobo, total_kobo, buyer_name, buyer_phone, delivery_address,
                  access_token_hash, payment_reference, expires_at, pin_locked, delivery_method,
                  created_at, paid_at, dispatched_at, delivered_at, inspection_deadline)
                VALUES (?,?,?,?,?,0,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, batch);

        // List: own orders in the seven visible states, newest first, id descending on ties, at most 100.
        List<Stored> expected = stored.stream()
                .filter(o -> o.spec().mine() && !UNPAID.contains(o.spec().state()))
                .sorted(Comparator.comparing(Stored::createdAt).reversed()
                        .thenComparing(o -> o.id().toString(), Comparator.reverseOrder()))
                .limit(100)
                .toList();
        List<SellerOrderSummary> actual = SERVICE.list(me);
        assertThat(actual.stream().map(SellerOrderSummary::orderId).toList())
                .isEqualTo(expected.stream().map(Stored::id).toList());
        for (int i = 0; i < expected.size(); i++) {
            Spec s = expected.get(i).spec();
            SellerOrderSummary a = actual.get(i);
            assertThat(a.state()).isEqualTo(s.state());
            assertThat(a.totalKobo()).isEqualTo(s.price());
            assertThat(a.productId()).isEqualTo(myProduct);
            assertThat(a.productName()).isEqualTo("mine");
            assertThat(a.productImageUrl()).isEqualTo("https://res.cloudinary.com/kiosq-test/image/upload/mine.jpg");
            assertThat(a.createdAt()).isEqualTo(expected.get(i).createdAt());
        }

        // Detail for every order.
        String missing = UUID.randomUUID().toString();
        for (Stored o : stored) {
            Spec s = o.spec();
            if (s.mine() && !UNPAID.contains(s.state())) {
                SellerOrderDetail d = SERVICE.detail(me, o.id().toString());
                assertThat(d.orderId()).isEqualTo(o.id());
                assertThat(d.state()).isEqualTo(s.state());
                assertThat(d.totalKobo()).isEqualTo(s.price());
                assertThat(d.payoutKobo()).isEqualTo(s.price() - s.fee());
                assertThat(d.pinLocked()).isEqualTo(s.pinLocked());
                assertThat(d.buyerPhone()).isEqualTo("08031234567");
                assertThat(d.deliveryAddress()).isEqualTo("Address");
                assertThat(d.deliveryMethod() == null ? null : d.deliveryMethod().name()).isEqualTo(s.method());
                assertThat(d.inspectionDeadline() != null).isEqualTo(s.hasDeadline());
                assertThat(d.productImageUrl()).isEqualTo("https://res.cloudinary.com/kiosq-test/image/upload/mine.jpg");
            } else {
                assertNotFound(me, o.id().toString());
            }
        }
        assertNotFound(me, missing);
        assertNotFound(me, "not-a-uuid");
        assertNotFound(me, "");
        assertNotFound(me, null);
    }

    @Property(tries = 1)
    void visibleStatesAreEnumMinusUnpaid() {
        Set<String> expected = Arrays.stream(OrderState.values())
                .filter(s -> !UNPAID.contains(s)).map(Enum::name).collect(Collectors.toSet());
        assertThat(Set.copyOf(SellerOrderQueryRepository.VISIBLE_STATES)).isEqualTo(expected);
        assertThat(SellerOrderQueryRepository.VISIBLE_STATES).hasSize(7);
    }

    private static void assertNotFound(UUID seller, String id) {
        assertThatThrownBy(() -> SERVICE.detail(seller, id))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(ErrorCode.NOT_FOUND);
                    assertThat(e.getMessage()).isEqualTo(new ApiException(ErrorCode.NOT_FOUND).getMessage());
                });
    }

    private static Object[] row(UUID id, UUID sellerId, UUID productId, Spec s, Instant created) {
        boolean unpaid = UNPAID.contains(s.state());
        Timestamp ts = Timestamp.from(created);
        return new Object[] {id, productId, sellerId, s.state().name(), s.price(), s.fee(), s.price(),
                "Buyer", "08031234567", "Address", "0".repeat(64), unpaid ? null : "ref-" + id,
                Timestamp.from(created.plusSeconds(1800)), s.pinLocked(), s.method(), ts,
                unpaid ? null : Timestamp.from(created.plusSeconds(60)),
                unpaid ? null : Timestamp.from(created.plusSeconds(120)),
                unpaid ? null : Timestamp.from(created.plusSeconds(180)),
                s.hasDeadline() ? Timestamp.from(created.plusSeconds(86400)) : null};
    }

    private static UUID seller(String tag) {
        UUID id = UUID.randomUUID();
        JDBC.update("INSERT INTO sellers (id, email, password_hash, display_name, store_name) VALUES (?,?,?,?,?)",
                id, tag + "-" + id + "@example.com", "$2a$10$x", tag, tag);
        return id;
    }

    private static UUID product(UUID sellerId, String name) {
        UUID id = UUID.randomUUID();
        JDBC.update("INSERT INTO products (id, seller_id, name, image_url, asking_price_kobo, floor_price_kobo) VALUES (?,?,?,?,?,?)",
                id, sellerId, name, "https://res.cloudinary.com/kiosq-test/image/upload/" + name + ".jpg", 0L, 0L);
        return id;
    }
}
