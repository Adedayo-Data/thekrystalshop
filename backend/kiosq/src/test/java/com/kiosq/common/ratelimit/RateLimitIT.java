package com.kiosq.common.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kiosq.support.AbstractPostgresIT;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Rate limiting through the real security chain. Every test uses its own client address, so
 * buckets never collide. Needs Docker.
 *
 * <p>Validates: Requirements 16.2, 16.3, 16.5, 16.6, 16.8, 16.10, 16.11, 16.12, 16.17, 13.8, 13.9, 14.11
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "kiosq.ratelimit.auth.capacity=60",
        "kiosq.ratelimit.recover-ip.capacity=3",
        "kiosq.ratelimit.recover-order.capacity=2",
        "kiosq.ratelimit.deliver.capacity=2",
        "kiosq.ratelimit.webhook.capacity=2"
})
class RateLimitIT extends AbstractPostgresIT {

    private static final String ORIGIN = "http://localhost:5173";

    @Autowired MockMvc mvc;

    private int call(MockHttpServletRequestBuilder req, String ip) throws Exception {
        return mvc.perform(req.with(r -> {
            r.setRemoteAddr(ip);
            return r;
        })).andReturn().getResponse().getStatus();
    }

    private static MockHttpServletRequestBuilder recover(UUID order) {
        return post("/api/v1/orders/" + order + "/recover-token")
                .contentType(MediaType.APPLICATION_JSON).content("{\"buyerPhone\":\"08031234567\"}");
    }

    private void assertLimited(MockHttpServletRequestBuilder req, String ip) throws Exception {
        mvc.perform(req.with(r -> {
            r.setRemoteAddr(ip);
            return r;
        })).andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
    }

    private static MockHttpServletRequestBuilder login(String body) {
        return post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content(body);
    }

    @Test
    void authAdmitsSixtyThenRejectsSixtyFirst() throws Exception {
        // Empty bodies fail validation fast (no password hashing), so the bucket does not refill mid-test.
        for (int i = 0; i < 60; i++) {
            assertThat(call(login("{}"), "10.1.0.1"))
                    .as("request %d", i + 1).isNotEqualTo(429);
        }
        assertLimited(login("{}"), "10.1.0.1");
        // another client address has its own bucket
        assertThat(call(login("{\"identifier\":\"a@b.co\",\"password\":\"x\"}"), "10.1.0.2")).isNotEqualTo(429);
    }

    @Test
    void recoverTokenLimitedPerIp() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertThat(call(recover(UUID.randomUUID()), "10.2.0.1")).isNotEqualTo(429);
        }
        assertLimited(recover(UUID.randomUUID()), "10.2.0.1");
    }

    @Test
    void recoverTokenLimitedPerOrderAcrossAddresses() throws Exception {
        UUID order = UUID.randomUUID();
        assertThat(call(recover(order), "10.3.0.1")).isNotEqualTo(429);
        assertThat(call(recover(order), "10.3.0.2")).isNotEqualTo(429);
        assertLimited(recover(order), "10.3.0.3");
        // a different order from a fresh address is unaffected
        assertThat(call(recover(UUID.randomUUID()), "10.3.0.4")).isNotEqualTo(429);
    }

    @Test
    void deliverLimitedPerIp() throws Exception {
        String path = "/api/v1/seller/orders/" + UUID.randomUUID() + "/deliver";
        for (int i = 0; i < 2; i++) {
            assertThat(call(post(path).contentType(MediaType.APPLICATION_JSON).content("{}"), "10.4.0.1"))
                    .isNotEqualTo(429);
        }
        assertLimited(post(path).contentType(MediaType.APPLICATION_JSON).content("{}"), "10.4.0.1");
    }

    @Test
    void webhookLimitedPerIp() throws Exception {
        for (int i = 0; i < 2; i++) {
            assertThat(call(post("/api/v1/webhooks/flutterwave").contentType(MediaType.APPLICATION_JSON)
                    .content("{}"), "10.5.0.1")).isNotEqualTo(429);
        }
        assertLimited(post("/api/v1/webhooks/flutterwave").contentType(MediaType.APPLICATION_JSON).content("{}"),
                "10.5.0.1");
    }

    @Test
    void limitedResponseCarriesCorsOnlyForAllowedOrigin() throws Exception {
        for (int i = 0; i < 2; i++) {
            call(post("/api/v1/webhooks/flutterwave").contentType(MediaType.APPLICATION_JSON).content("{}"),
                    "10.6.0.1");
        }
        MvcResult allowed = mvc.perform(post("/api/v1/webhooks/flutterwave").header("Origin", ORIGIN)
                .contentType(MediaType.APPLICATION_JSON).content("{}").with(r -> {
                    r.setRemoteAddr("10.6.0.1");
                    return r;
                })).andExpect(status().isTooManyRequests()).andReturn();
        assertThat(allowed.getResponse().getHeader("Access-Control-Allow-Origin")).isEqualTo(ORIGIN);

        MvcResult other = mvc.perform(post("/api/v1/webhooks/flutterwave").header("Origin", "https://evil.example")
                .contentType(MediaType.APPLICATION_JSON).content("{}").with(r -> {
                    r.setRemoteAddr("10.6.0.1");
                    return r;
                })).andReturn();
        assertThat(other.getResponse().getHeader("Access-Control-Allow-Origin")).isNull();
    }

    @Test
    void pastLimitInvalidJsonStillGets429() throws Exception {
        for (int i = 0; i < 70; i++) {
            call(login("{}"), "10.7.0.1");
        }
        assertLimited(login("{not json"), "10.7.0.1");
    }

    @Test
    void orderCreationAndProductEndpointsAreNeverLimited() throws Exception {
        for (int i = 0; i < 80; i++) {
            assertThat(call(post("/api/v1/orders").contentType(MediaType.APPLICATION_JSON).content("{}"),
                    "10.8.0.1")).isNotEqualTo(429);
            assertThat(call(get("/api/v1/products/" + UUID.randomUUID()), "10.8.0.1")).isNotEqualTo(429);
        }
    }

    @Test
    void clientForwardedForDoesNotChangeBucket() throws Exception {
        for (int i = 0; i < 2; i++) {
            call(post("/api/v1/webhooks/flutterwave").contentType(MediaType.APPLICATION_JSON).content("{}")
                    .header("X-Forwarded-For", "203.0.113." + i), "10.9.0.1");
        }
        assertLimited(post("/api/v1/webhooks/flutterwave").contentType(MediaType.APPLICATION_JSON).content("{}")
                .header("X-Forwarded-For", "198.51.100.77"), "10.9.0.1");
    }
}
