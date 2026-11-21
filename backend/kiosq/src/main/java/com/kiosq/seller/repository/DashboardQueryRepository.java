package com.kiosq.seller.repository;

import com.kiosq.seller.dto.DashboardSummary;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class DashboardQueryRepository {

    static final String SQL = """
            SELECT
              CAST(COALESCE(SUM(item_price_kobo - seller_fee_kobo)
                    FILTER (WHERE state IN ('PAID','DISPATCHED','DELIVERED','DISPUTED')), 0) AS BIGINT) AS locked_in_escrow_kobo,
              CAST(COALESCE(SUM(item_price_kobo - seller_fee_kobo)
                    FILTER (WHERE state = 'RELEASABLE'), 0) AS BIGINT)                                  AS available_payout_kobo,
              COUNT(*) FILTER (WHERE state = 'DISPATCHED')                                              AS awaiting_pin_count,
              COUNT(*) FILTER (WHERE state = 'PAID_OUT')                                                AS deals_completed_count,
              COUNT(*) FILTER (WHERE state = 'PAID')                                                    AS paid_order_count
            FROM orders
            WHERE seller_id = ?
              AND state IN ('PAID','DISPATCHED','DELIVERED','DISPUTED','RELEASABLE','PAID_OUT')
            """;

    private final JdbcTemplate jdbc;

    public DashboardQueryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public DashboardSummary summarize(UUID sellerId) {
        return jdbc.queryForObject(SQL,
                (rs, i) -> new DashboardSummary(
                        rs.getLong("available_payout_kobo"),
                        rs.getLong("locked_in_escrow_kobo"),
                        rs.getLong("awaiting_pin_count"),
                        rs.getLong("deals_completed_count"),
                        rs.getLong("paid_order_count")),
                sellerId);
    }
}
