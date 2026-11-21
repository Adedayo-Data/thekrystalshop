package com.kiosq.product.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.common.StrictJson;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Records an anonymous page view or Buy tap for the admin's link activity. Public and rate limited. A visitor counts
 * once per product, event and day. An unknown or inactive product is ignored silently, so nothing is revealed.
 */
@RestController
@RequestMapping("/api/v1/products")
public class ProductEventController {

    private static final Set<String> TYPES = Set.of("VIEW", "BUY_TAP");
    private static final Pattern VISITOR = Pattern.compile("^[A-Za-z0-9-]{16,64}$");

    private final JdbcTemplate jdbc;

    public ProductEventController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostMapping("/{id}/events")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void record(@PathVariable("id") String rawId, @RequestBody JsonNode body) {
        UUID productId;
        try {
            productId = UUID.fromString(rawId);
        } catch (IllegalArgumentException e) {
            return;
        }
        String type = body == null ? null : StrictJson.text(body.get("type")).orElse(null);
        String visitor = body == null ? null : StrictJson.text(body.get("visitorId")).orElse(null);
        if (type == null || !TYPES.contains(type) || visitor == null || !VISITOR.matcher(visitor).matches()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "type or visitorId is not valid.");
        }
        jdbc.update("""
                INSERT INTO product_events (product_id, seller_id, event_type, visitor_id, event_day)
                SELECT p.id, p.seller_id, ?, ?, (now() AT TIME ZONE 'UTC')::date
                FROM products p WHERE p.id = ? AND p.active = TRUE
                ON CONFLICT DO NOTHING
                """, type, visitor, productId);
    }
}
