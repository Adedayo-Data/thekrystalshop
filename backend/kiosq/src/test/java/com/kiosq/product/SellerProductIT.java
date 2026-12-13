package com.kiosq.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kiosq.auth.service.JwtIssuer;
import com.kiosq.support.AbstractPostgresIT;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Seller product endpoints through MockMvc, the real security chain and PostgreSQL. Needs Docker.
 *
 * <p>Validates: Requirements 7.1, 7.2, 7.5, 7.6, 7.7, 7.8, 7.10, 8.1, 8.3, 8.8, 8.9, 14.5
 */
@AutoConfigureMockMvc
class SellerProductIT extends AbstractPostgresIT {

    private static final String BASE = "/api/v1/seller/products";
    private static final String IMG = "https://res.cloudinary.com/kiosq-test/image/upload/v1/a.jpg";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired JwtIssuer jwt;

    private int seq;

    private String registerSeller() throws Exception {
        int n = ++seq;
        String body = """
                {"fullName":"Ada Obi","storeName":"Store %d","email":"s%d@example.com",
                 "whatsappPhone":"0803000%04d","password":"S3cret-Passw0rd!"}""".formatted(n, n, n);
        MvcResult r = mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn();
        return json.readTree(r.getResponse().getContentAsString()).get("token").asText();
    }

    private static String item(String name, long asking, long floor) {
        return """
                {"name":"%s","description":"d","imageUrl":"%s","askingPriceKobo":%d%s}"""
                .formatted(name, IMG, asking, floor == 0 ? "" : ",\"floorPriceKobo\":" + floor);
    }

    private static String batch(int count) {
        List<String> items = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            items.add(item("P" + i, 100_000, 0));
        }
        return "{\"products\":[" + String.join(",", items) + "]}";
    }

    private ResultActions send(MockHttpServletRequestBuilder b, String token, String body) throws Exception {
        if (token != null) {
            b.header("Authorization", "Bearer " + token);
        }
        if (body != null) {
            b.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(b);
    }

    private int count() {
        return jdbc.queryForObject("SELECT count(*) FROM products", Integer.class);
    }

    private String createOne(String token, String name) throws Exception {
        String res = send(post(BASE), token, item(name, 500_000, 400_000))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(res).get("id").asText();
    }

    @Test
    void singleCreateDefaultsFloorToAskingAndKeepsGivenFloor() throws Exception {
        String t = registerSeller();
        send(post(BASE), t, item("Lace", 500_000, 0)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.askingPriceKobo").value(500_000))
                .andExpect(jsonPath("$.floorPriceKobo").value(500_000))
                .andExpect(jsonPath("$.active").value(true));
        send(post(BASE), t, item("Ankara", 500_000, 300_000)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.floorPriceKobo").value(300_000));
    }

    @Test
    void batchOf20SucceedsAndBatchOf21IsRejected() throws Exception {
        String t = registerSeller();
        send(post(BASE + "/batch"), t, batch(21)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(count()).isZero();
        send(post(BASE + "/batch"), t, batch(20)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.length()").value(20));
        assertThat(count()).isEqualTo(20);
        send(post(BASE), t, item("Extra", 100_000, 0)).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("PRODUCT_LIMIT_EXCEEDED"));
        assertThat(count()).isEqualTo(20);
    }

    @Test
    void invalidFourthItemNamesItAndCreatesNothing() throws Exception {
        String t = registerSeller();
        String body = "{\"products\":[" + item("A", 100_000, 0) + "," + item("B", 100_000, 0) + ","
                + item("C", 100_000, 0) + ",{\"name\":\"\",\"imageUrl\":\"" + IMG
                + "\",\"askingPriceKobo\":100000}]}";
        send(post(BASE + "/batch"), t, body).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value(containsString("products[3]")));
        assertThat(count()).isZero();
    }

    @Test
    void batchBeyondRemainingCapacityIsRejectedWhole() throws Exception {
        String t = registerSeller();
        send(post(BASE + "/batch"), t, batch(15)).andExpect(status().isCreated());
        send(post(BASE + "/batch"), t, batch(6)).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("PRODUCT_LIMIT_EXCEEDED"));
        assertThat(count()).isEqualTo(15);
    }

    @Test
    void concurrentCreatesNeverExceedTheCap() throws Exception {
        String t = registerSeller();
        send(post(BASE + "/batch"), t, batch(15)).andExpect(status().isCreated());
        int n = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(n);
        List<Integer> statuses = new ArrayList<>();
        try {
            List<Future<Integer>> fs = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                String body = item("C" + i, 100_000, 0);
                fs.add(pool.submit(() -> {
                    start.await();
                    return send(post(BASE), t, body).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            for (Future<Integer> f : fs) {
                statuses.add(f.get());
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(statuses.stream().filter(s -> s == 201).count()).isEqualTo(5);
        assertThat(statuses.stream().filter(s -> s == 422).count()).isEqualTo(3);
        assertThat(count()).isEqualTo(20);
    }

    @Test
    void updateChangesFields() throws Exception {
        String t = registerSeller();
        String id = createOne(t, "Old");
        send(put(BASE + "/" + id), t, item("New", 600_000, 550_000).replace("}", ",\"active\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("New"))
                .andExpect(jsonPath("$.askingPriceKobo").value(600_000))
                .andExpect(jsonPath("$.floorPriceKobo").value(550_000));
    }

    @Test
    void hidingGivesPublic404AndLeavesOrdersUntouched() throws Exception {
        String t = registerSeller();
        String id = createOne(t, "Hide me");
        mvc.perform(get("/api/v1/products/" + id)).andExpect(status().isOk());

        UUID orderId = UUID.randomUUID();
        UUID sellerId = jdbc.queryForObject("SELECT seller_id FROM products", UUID.class);
        jdbc.update("""
                INSERT INTO orders (id, product_id, seller_id, state, item_price_kobo, buyer_fee_kobo,
                  seller_fee_kobo, total_kobo, buyer_name, buyer_phone, delivery_address, access_token_hash,
                  expires_at) VALUES (?, ?, ?, 'CREATED', 500000, 0, 0, 500000, 'B', '08031111111', 'Addr',
                  repeat('a', 64), now() + interval '30 minutes')""",
                orderId, UUID.fromString(id), sellerId);

        send(put(BASE + "/" + id), t, item("Hide me", 500_000, 400_000).replace("}", ",\"active\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));
        mvc.perform(get("/api/v1/products/" + id)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
        assertThat(jdbc.queryForObject("SELECT state FROM orders WHERE id = ?", String.class, orderId))
                .isEqualTo("CREATED");
        send(get(BASE), t, null).andExpect(jsonPath("$[0].active").value(false));
    }

    @Test
    void listIsNewestFirstAndScopedToTheSeller() throws Exception {
        String t = registerSeller();
        String other = registerSeller();
        createOne(t, "first");
        // The test clock is frozen. Without this both products share one created_at and the order is random.
        clock.advance(java.time.Duration.ofSeconds(1));
        createOne(t, "second");
        createOne(other, "theirs");
        String res = send(get(BASE), t, null).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        JsonNode arr = json.readTree(res);
        assertThat(arr).hasSize(2);
        assertThat(arr.get(0).get("name").asText()).isEqualTo("second");
        assertThat(arr.get(1).get("name").asText()).isEqualTo("first");
    }

    @Test
    void otherSellersProductIs404OnUpdate() throws Exception {
        String t = registerSeller();
        String other = registerSeller();
        String id = createOne(t, "Mine");
        send(put(BASE + "/" + id), other, item("Stolen", 100_000, 0)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        assertThat(jdbc.queryForObject("SELECT name FROM products", String.class)).isEqualTo("Mine");
    }

    @Test
    void missingOrWrongRoleTokenIsRejected() throws Exception {
        send(get(BASE), null, null).andExpect(status().isUnauthorized());
        send(post(BASE), null, item("X", 100_000, 0)).andExpect(status().isUnauthorized());
        send(get(BASE), "garbage", null).andExpect(status().isUnauthorized());
        UUID adminId = UUID.randomUUID();
        jdbc.update("INSERT INTO admins (id, email, password_hash) VALUES (?, 'a@example.com', 'x')", adminId);
        String adminToken = jwt.issue(adminId, JwtIssuer.Role.ADMIN);
        send(get(BASE), adminToken, null).andExpect(status().isForbidden());
        send(post(BASE), adminToken, item("X", 100_000, 0)).andExpect(status().isForbidden());
        assertThat(count()).isZero();
    }

    @Test
    void floorPriceNeverAppearsInPublicResponse() throws Exception {
        String t = registerSeller();
        String id = createOne(t, "Lace bundle");
        String body = mvc.perform(get("/api/v1/products/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.floorPriceKobo").doesNotExist())
                .andExpect(jsonPath("$.askingPriceKobo").doesNotExist())
                .andExpect(jsonPath("$.priceKobo").value(500_000))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("400000").doesNotContainIgnoringCase("floor");
    }
}
