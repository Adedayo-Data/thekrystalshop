package com.kiosq.admin.service;

import com.kiosq.admin.dto.ActivityRow;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Read-only link activity per product, computed in SQL. */
@Service
public class AdminActivityService {

    private static final String SQL = """
            SELECT p.id AS product_id, p.name AS product_name, s.id AS seller_id, s.store_name,
              COUNT(DISTINCT e.visitor_id) FILTER (WHERE e.event_type = 'VIEW' AND e.created_at >= now() - interval '24 hours') AS v24,
              COUNT(DISTINCT e.visitor_id) FILTER (WHERE e.event_type = 'VIEW' AND e.created_at >= now() - interval '7 days') AS v7,
              COUNT(DISTINCT e.visitor_id) FILTER (WHERE e.event_type = 'VIEW') AS vall,
              COUNT(DISTINCT e.visitor_id) FILTER (WHERE e.event_type = 'BUY_TAP' AND e.created_at >= now() - interval '24 hours') AS b24,
              COUNT(DISTINCT e.visitor_id) FILTER (WHERE e.event_type = 'BUY_TAP' AND e.created_at >= now() - interval '7 days') AS b7,
              COUNT(DISTINCT e.visitor_id) FILTER (WHERE e.event_type = 'BUY_TAP') AS ball,
              (SELECT COUNT(*) FROM orders o WHERE o.product_id = p.id) AS orders_created,
              (SELECT COUNT(*) FROM orders o WHERE o.product_id = p.id
                  AND o.state NOT IN ('CREATED', 'EXPIRED', 'CANCELLED')) AS orders_paid
            FROM products p
            JOIN sellers s ON s.id = p.seller_id
            LEFT JOIN product_events e ON e.product_id = p.id
            GROUP BY p.id, p.name, s.id, s.store_name, p.created_at
            ORDER BY vall DESC, p.created_at DESC
            LIMIT 500
            """;

    private final JdbcTemplate jdbc;

    public AdminActivityService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<ActivityRow> list() {
        return jdbc.query(SQL, (rs, i) -> new ActivityRow(
                rs.getObject("product_id", UUID.class), rs.getString("product_name"),
                rs.getObject("seller_id", UUID.class), rs.getString("store_name"),
                rs.getLong("v24"), rs.getLong("v7"), rs.getLong("vall"),
                rs.getLong("b24"), rs.getLong("b7"), rs.getLong("ball"),
                rs.getLong("orders_created"), rs.getLong("orders_paid")));
    }
}
