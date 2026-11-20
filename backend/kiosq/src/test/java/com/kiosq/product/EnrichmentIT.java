package com.kiosq.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kiosq.order.service.TokenService;
import com.kiosq.support.AbstractPostgresIT;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * Public product view and buyer order view enrichment against real PostgreSQL.
 *
 * <p>Validates: Requirements 11.1, 11.2, 11.3, 12.1, 12.2, 12.3, 12.5, 12.6, 13.7
 */
@AutoConfigureMockMvc
class EnrichmentIT extends AbstractPostgresIT {

    private static final String TOKEN = "buyer-token-for-enrichment-test";
    private static final String IMAGE = "https://res.cloudinary.com/kiosq-test/image/upload/v1/kiosq/a.jpg";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private TokenService tokenService;

    private JdbcTemplate jdbc() {
        return new JdbcTemplate(dataSource);
    }

    private UUID insertSeller(String storeName) {
        UUID id = UUID.randomUUID();
        jdbc().update("INSERT INTO sellers (id, email, password_hash, display_name, store_name) "
                + "VALUES (?, ?, 'h', 'Seller', ?)", id, id + "@example.com", storeName);
        return id;
    }

    private UUID insertProduct(UUID sellerId, String description) {
        UUID id = UUID.randomUUID();
        jdbc().update("INSERT INTO products (id, seller_id, name, description, asking_price_kobo, floor_price_kobo, "
                + "image_url) VALUES (?, ?, 'Ankara fabric', ?, 500000, 123457, ?)", id, sellerId, description, IMAGE);
        return id;
    }

    private UUID insertOrder(UUID sellerId, UUID productId) {
        UUID id = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc().update("INSERT INTO orders (id, product_id, seller_id, state, item_price_kobo, buyer_fee_kobo, "
                + "seller_fee_kobo, total_kobo, buyer_name, buyer_phone, delivery_address, access_token_hash, "
                + "expires_at, created_at) VALUES (?, ?, ?, 'CREATED', 500000, 0, 0, 500000, 'Buyer', "
                + "'08000000000', 'Lagos', ?, ?, ?)", id, productId, sellerId, tokenService.hash(TOKEN),
                Timestamp.from(Instant.now().plus(30, ChronoUnit.MINUTES)), now);
        return id;
    }

    @Test
    void publicProductHasOldFieldsStoreNameAndNoFloorPrice() throws Exception {
        UUID productId = insertProduct(insertSeller("Ada Fabrics"), "Nice");
        String body = mvc.perform(MockMvcRequestBuilders.get("/api/v1/products/" + productId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(productId.toString()))
                .andExpect(jsonPath("$.name").value("Ankara fabric"))
                .andExpect(jsonPath("$.description").value("Nice"))
                .andExpect(jsonPath("$.priceKobo").value(500000))
                .andExpect(jsonPath("$.imageUrl").value(IMAGE))
                .andExpect(jsonPath("$.sellerStoreName").value("Ada Fabrics"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContainIgnoringCase("floor").doesNotContain("123457");
    }

    @Test
    void nullDescriptionIsStillWrittenAsNull() throws Exception {
        UUID productId = insertProduct(insertSeller("Ada Fabrics"), null);
        String body = mvc.perform(MockMvcRequestBuilders.get("/api/v1/products/" + productId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value((Object) null))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("\"description\":null");
    }

    @Test
    void productNotFoundCarriesNoSellerData() throws Exception {
        insertProduct(insertSeller("Ada Fabrics"), "x");
        String body = mvc.perform(MockMvcRequestBuilders.get("/api/v1/products/" + UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("sellerStoreName").doesNotContain("Ada Fabrics");
    }

    @Test
    void orderViewHasNewFieldsAndReflectsStoreRename() throws Exception {
        UUID sellerId = insertSeller("Ada Fabrics");
        UUID orderId = insertOrder(sellerId, insertProduct(sellerId, "d"));

        mvc.perform(MockMvcRequestBuilders.get("/api/v1/orders/" + orderId).header("X-Order-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productName").value("Ankara fabric"))
                .andExpect(jsonPath("$.productImageUrl").value(IMAGE))
                .andExpect(jsonPath("$.sellerStoreName").value("Ada Fabrics"));

        jdbc().update("UPDATE sellers SET store_name = 'New Name' WHERE id = ?", sellerId);
        mvc.perform(MockMvcRequestBuilders.get("/api/v1/orders/" + orderId).header("X-Order-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sellerStoreName").value("New Name"));
    }

    @Test
    void orderViewOmitsNewFieldsWhenProductIsGone() throws Exception {
        UUID sellerId = insertSeller("Ada Fabrics");
        UUID productId = insertProduct(sellerId, "d");
        UUID orderId = insertOrder(sellerId, productId);
        // Skip the foreign key check on one connection so the lookup finds nothing.
        jdbc().execute((java.sql.Connection c) -> {
            try (var st = c.createStatement()) {
                st.execute("SET session_replication_role = replica");
                st.execute("DELETE FROM products WHERE id = '" + productId + "'");
                st.execute("SET session_replication_role = DEFAULT");
            }
            return null;
        });

        mvc.perform(MockMvcRequestBuilders.get("/api/v1/orders/" + orderId).header("X-Order-Token", TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(orderId.toString()))
                .andExpect(jsonPath("$.productName").doesNotExist())
                .andExpect(jsonPath("$.productImageUrl").doesNotExist())
                .andExpect(jsonPath("$.sellerStoreName").doesNotExist());
    }

    @Test
    void badOrMissingTokenGivesForbiddenWithoutProductData() throws Exception {
        UUID sellerId = insertSeller("Ada Fabrics");
        UUID orderId = insertOrder(sellerId, insertProduct(sellerId, "d"));
        for (org.springframework.test.web.servlet.RequestBuilder req : new org.springframework.test.web.servlet.RequestBuilder[] {
                MockMvcRequestBuilders.get("/api/v1/orders/" + orderId).header("X-Order-Token", "wrong"),
                MockMvcRequestBuilders.get("/api/v1/orders/" + orderId)}) {
            String body = mvc.perform(req)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                    .andReturn().getResponse().getContentAsString();
            assertThat(body).doesNotContain("productName").doesNotContain("sellerStoreName")
                    .doesNotContain("Ada Fabrics").doesNotContain("Ankara");
        }
    }
}
