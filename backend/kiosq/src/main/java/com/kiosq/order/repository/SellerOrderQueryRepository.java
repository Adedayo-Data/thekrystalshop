package com.kiosq.order.repository;

import com.kiosq.order.dto.SellerOrderDetail;
import com.kiosq.order.dto.SellerOrderSummary;
import com.kiosq.order.entity.DeliveryMethod;
import com.kiosq.order.entity.OrderState;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Read-only seller order queries. Every query filters on the seller id taken from the principal. */
@Repository
public class SellerOrderQueryRepository {

    /** The states a seller may see (everything except CREATED, EXPIRED and CANCELLED). */
    public static final List<String> VISIBLE_STATES =
            List.of("PAID", "DISPATCHED", "DELIVERED", "RELEASABLE", "PAID_OUT", "DISPUTED", "REFUNDED");

    private static final String STATE_LIST = "'" + String.join("','", VISIBLE_STATES) + "'";

    private static final String LIST_SQL = """
            SELECT o.id, o.product_id, p.name, o.state, o.total_kobo, o.buyer_name,
                   o.created_at, o.paid_at, o.dispatched_at, o.delivered_at,
                   p.image_url
            FROM orders o JOIN products p ON p.id = o.product_id
            WHERE o.seller_id = ?
              AND o.state IN (%s)
            ORDER BY o.created_at DESC, o.id DESC
            LIMIT ?
            """.formatted(STATE_LIST);

    private static final String DETAIL_SQL = """
            SELECT o.id, o.product_id, p.name, o.state, o.total_kobo, o.buyer_name,
                   o.created_at, o.paid_at, o.dispatched_at, o.delivered_at,
                   o.buyer_phone, o.delivery_address, o.delivery_method, o.inspection_deadline,
                   p.image_url, (o.item_price_kobo - o.seller_fee_kobo) AS payout_kobo, o.pin_locked
            FROM orders o JOIN products p ON p.id = o.product_id
            WHERE o.id = ? AND o.seller_id = ?
              AND o.state IN (%s)
            """.formatted(STATE_LIST);

    private final JdbcTemplate jdbc;

    public SellerOrderQueryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<SellerOrderSummary> findVisible(UUID sellerId, int limit) {
        return jdbc.query(LIST_SQL, (rs, i) -> new SellerOrderSummary(
                rs.getObject("id", UUID.class),
                rs.getObject("product_id", UUID.class),
                rs.getString("name"),
                OrderState.valueOf(rs.getString("state")),
                rs.getLong("total_kobo"),
                rs.getString("buyer_name"),
                instant(rs, "created_at"),
                instant(rs, "paid_at"),
                instant(rs, "dispatched_at"),
                instant(rs, "delivered_at"),
                rs.getString("image_url")), sellerId, limit);
    }

    public Optional<SellerOrderDetail> findVisibleOne(UUID sellerId, UUID orderId) {
        return jdbc.query(DETAIL_SQL, (rs, i) -> {
            String method = rs.getString("delivery_method");
            return new SellerOrderDetail(
                    rs.getObject("id", UUID.class),
                    rs.getObject("product_id", UUID.class),
                    rs.getString("name"),
                    OrderState.valueOf(rs.getString("state")),
                    rs.getLong("total_kobo"),
                    rs.getString("buyer_name"),
                    instant(rs, "created_at"),
                    instant(rs, "paid_at"),
                    instant(rs, "dispatched_at"),
                    instant(rs, "delivered_at"),
                    rs.getString("buyer_phone"),
                    rs.getString("delivery_address"),
                    method == null ? null : DeliveryMethod.valueOf(method),
                    instant(rs, "inspection_deadline"),
                    rs.getString("image_url"),
                    rs.getLong("payout_kobo"),
                    rs.getBoolean("pin_locked"));
        }, orderId, sellerId).stream().findFirst();
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp ts = rs.getTimestamp(column);
        return ts == null ? null : ts.toInstant();
    }
}
