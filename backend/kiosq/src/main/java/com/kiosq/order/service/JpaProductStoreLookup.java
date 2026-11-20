package com.kiosq.order.service;

import com.kiosq.order.dto.ProductStoreInfo;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** One read-only query for the product and its seller's store name. Reads current values, no floor price. */
@Component
class JpaProductStoreLookup implements ProductStoreLookup {

    private static final String SQL = "SELECT p.name, p.image_url, s.store_name "
            + "FROM products p JOIN sellers s ON s.id = p.seller_id WHERE p.id = ?";

    private final JdbcTemplate jdbc;

    JpaProductStoreLookup(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<ProductStoreInfo> find(UUID productId) {
        if (productId == null) {
            return Optional.empty();
        }
        return jdbc.query(SQL,
                        (rs, i) -> new ProductStoreInfo(rs.getString(1), rs.getString(2), rs.getString(3)),
                        productId)
                .stream().findFirst();
    }
}
