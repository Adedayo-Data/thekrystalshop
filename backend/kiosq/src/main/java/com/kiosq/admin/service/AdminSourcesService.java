package com.kiosq.admin.service;

import com.kiosq.admin.dto.SourceRow;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Read-only signup funnel per ?ref= tag, computed in SQL. */
@Service
public class AdminSourcesService {

    private static final String SQL = """
            SELECT COALESCE(s.signup_source, '(none)') AS source,
              COUNT(*) AS signups,
              COUNT(*) FILTER (WHERE EXISTS (SELECT 1 FROM products p WHERE p.seller_id = s.id)) AS with_product,
              COUNT(*) FILTER (WHERE EXISTS (SELECT 1 FROM product_events e WHERE e.seller_id = s.id)) AS with_visits,
              COUNT(*) FILTER (WHERE EXISTS (SELECT 1 FROM orders o WHERE o.seller_id = s.id
                    AND o.state NOT IN ('CREATED', 'EXPIRED', 'CANCELLED'))) AS with_paid_order,
              COUNT(*) FILTER (WHERE EXISTS (SELECT 1 FROM orders o WHERE o.seller_id = s.id
                    AND o.state IN ('DELIVERED', 'RELEASABLE', 'PAID_OUT'))) AS with_completed_deal
            FROM sellers s
            GROUP BY COALESCE(s.signup_source, '(none)')
            ORDER BY signups DESC, source
            LIMIT 200
            """;

    private final JdbcTemplate jdbc;

    public AdminSourcesService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<SourceRow> list() {
        return jdbc.query(SQL, (rs, i) -> new SourceRow(rs.getString("source"), rs.getLong("signups"),
                rs.getLong("with_product"), rs.getLong("with_visits"), rs.getLong("with_paid_order"),
                rs.getLong("with_completed_deal")));
    }
}
