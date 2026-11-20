package com.kiosq.auth;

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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Login throttle at the production default of 10 failures per window. Needs Docker. The throttle is in memory and
 * survives the database cleanup, so every test uses identifiers of its own.
 *
 * <p>Validates: Requirements 2.14, 16.18, 16.19, 16.20, 16.21, 16.22, 16.23, 14.11
 */
@AutoConfigureMockMvc
@TestPropertySource(properties = "kiosq.ratelimit.login-failures.max=10")
class LoginThrottleIT extends AbstractPostgresIT {

    private static final String PASSWORD = "S3cret-Passw0rd!";
    private static final String WRONG = "wrong-password-1";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static String phone() {
        long n = Math.abs(UUID.randomUUID().getLeastSignificantBits()) % 100_000_000L;
        return "0803" + String.format("%08d", n).substring(0, 7);
    }

    private void insertSeller(String email, String phone) throws Exception {
        send("/api/v1/auth/register", ("{\"fullName\":\"Ada Obi\",\"storeName\":\"Ada Fabrics\",\"email\":\"%s\","
                + "\"whatsappPhone\":\"%s\",\"password\":\"%s\"}").formatted(email, phone, PASSWORD))
                .andExpect(status().isCreated());
    }

    private void insertAdmin(String email) {
        jdbc.update("INSERT INTO admins (id, email, password_hash) VALUES (?, ?, ?)",
                UUID.randomUUID(), email, encoder.encode(PASSWORD));
    }

    private ResultActions seller(String identifier, String password) throws Exception {
        return send("/api/v1/auth/login", "{\"identifier\":\"%s\",\"password\":\"%s\"}".formatted(identifier, password));
    }

    private ResultActions admin(String email, String password) throws Exception {
        return send("/api/v1/auth/admin/login", "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password));
    }

    private ResultActions send(String path, String body) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void expectLimited(ResultActions r) throws Exception {
        r.andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
    }

    @Test
    void eleventhAttemptIsLimitedEvenWithCorrectPassword() throws Exception {
        String email = "t1-" + unique() + "@example.com";
        insertSeller(email, phone());
        for (int i = 0; i < 10; i++) {
            seller(email, WRONG).andExpect(status().isUnauthorized());
        }
        expectLimited(seller(email, WRONG));
        expectLimited(seller(email, PASSWORD));
    }

    @Test
    void successBeforeTenthFailureClearsTheCount() throws Exception {
        String email = "t2-" + unique() + "@example.com";
        insertSeller(email, phone());
        for (int i = 0; i < 9; i++) {
            seller(email, WRONG).andExpect(status().isUnauthorized());
        }
        seller(email, PASSWORD).andExpect(status().isOk());
        for (int i = 0; i < 10; i++) {
            seller(email, WRONG).andExpect(status().isUnauthorized());
        }
        expectLimited(seller(email, WRONG));
    }

    @Test
    void unknownIdentifiersThrottleTheSame() throws Exception {
        String email = "ghost-" + unique() + "@example.com";
        for (int i = 0; i < 10; i++) {
            seller(email, WRONG).andExpect(status().isUnauthorized());
        }
        expectLimited(seller(email, WRONG));
    }

    @Test
    void badRequestBetweenAttemptsDoesNotCount() throws Exception {
        String email = "t4-" + unique() + "@example.com";
        insertSeller(email, phone());
        for (int i = 0; i < 10; i++) {
            seller(email, WRONG).andExpect(status().isUnauthorized());
            send("/api/v1/auth/login", "{\"identifier\":\"" + email + "\"}").andExpect(status().isBadRequest());
        }
        expectLimited(seller(email, PASSWORD));
    }

    @Test
    void adminAndSellerKeysAreIndependent() throws Exception {
        String email = "t5-" + unique() + "@example.com";
        insertSeller(email, phone());
        insertAdmin(email);
        for (int i = 0; i < 10; i++) {
            seller(email, WRONG).andExpect(status().isUnauthorized());
        }
        expectLimited(seller(email, PASSWORD));
        admin(email, PASSWORD).andExpect(status().isOk());
        for (int i = 0; i < 10; i++) {
            admin(email, WRONG).andExpect(status().isUnauthorized());
        }
        expectLimited(admin(email, PASSWORD));
    }

    @Test
    void phoneSpellingsShareOneAllowance() throws Exception {
        String p = phone();
        insertSeller("t6-" + unique() + "@example.com", p);
        String intl = p.substring(0, 4) + " " + p.substring(4, 7) + "-" + p.substring(7);
        for (int i = 0; i < 5; i++) {
            seller(p, WRONG).andExpect(status().isUnauthorized());
            seller(intl, WRONG).andExpect(status().isUnauthorized());
        }
        expectLimited(seller(p, PASSWORD));
        expectLimited(seller(intl, PASSWORD));
    }

    @Test
    void emailSpellingsShareOneAllowance() throws Exception {
        String email = "t7-" + unique() + "@example.com";
        insertSeller(email, phone());
        for (int i = 0; i < 5; i++) {
            seller(email, WRONG).andExpect(status().isUnauthorized());
            seller("  " + email.toUpperCase() + " ", WRONG).andExpect(status().isUnauthorized());
        }
        expectLimited(seller(email, PASSWORD));
    }
}
