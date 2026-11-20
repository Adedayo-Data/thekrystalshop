package com.kiosq.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Register and login through MockMvc, the real security chain and PostgreSQL. Needs Docker.
 *
 * <p>Validates: Requirements 1.1, 1.7, 1.8, 1.9, 1.11, 1.12, 2.1, 2.2, 2.3, 2.6, 14.5
 */
@AutoConfigureMockMvc
class RegisterLoginIT extends AbstractPostgresIT {

    private static final String PASSWORD = "S3cret-Passw0rd!";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;

    private static String registerBody(String email, String phone) {
        return """
                {"fullName":"Ada Obi","storeName":"Ada Fabrics","email":"%s","whatsappPhone":"%s","password":"%s"}
                """.formatted(email, phone, PASSWORD);
    }

    private ResultActions postJson(String path, String body) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private int sellerCount() {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM sellers", Integer.class);
        return n == null ? 0 : n;
    }

    private void insertAdmin(String email) {
        jdbc.update("INSERT INTO admins (id, email, password_hash) VALUES (?, ?, ?)",
                UUID.randomUUID(), email, encoder.encode(PASSWORD));
    }

    private String login(String identifier) {
        return """
                {"identifier":"%s","password":"%s"}
                """.formatted(identifier, PASSWORD);
    }

    @Test
    void registerThenLoginByEmailAndByPhone() throws Exception {
        postJson("/api/v1/auth/register", registerBody("  Ada@Example.com ", "0803 123 4567"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.profile.email").value("ada@example.com"))
                .andExpect(jsonPath("$.profile.whatsappPhone").value("08031234567"))
                .andExpect(jsonPath("$.profile.password").doesNotExist())
                .andExpect(jsonPath("$.profile.passwordHash").doesNotExist());

        postJson("/api/v1/auth/login", login("ADA@example.com"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.profile.storeName").value("Ada Fabrics"));
        postJson("/api/v1/auth/login", login("08031234567"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.email").value("ada@example.com"));
    }

    @Test
    void duplicateEmailDifferingInCaseIsConflict() throws Exception {
        postJson("/api/v1/auth/register", registerBody("dup@example.com", "08031234567"))
                .andExpect(status().isCreated());
        postJson("/api/v1/auth/register", registerBody("DUP@Example.com", "08039999999"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("email")));
        assertThat(sellerCount()).isEqualTo(1);
    }

    @Test
    void duplicatePhoneIsConflict() throws Exception {
        postJson("/api/v1/auth/register", registerBody("one@example.com", "08031234567"))
                .andExpect(status().isCreated());
        postJson("/api/v1/auth/register", registerBody("two@example.com", "0803-123-4567"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("whatsappPhone")));
        assertThat(sellerCount()).isEqualTo(1);
    }

    @Test
    void eightConcurrentIdenticalRegistrationsCreateOneSeller() throws Exception {
        int n = 8;
        String body = registerBody("race@example.com", "08031234567");
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(n);
        List<Integer> statuses = new ArrayList<>();
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return postJson("/api/v1/auth/register", body).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            for (Future<Integer> f : futures) {
                statuses.add(f.get());
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(statuses.stream().filter(s -> s == 201).count()).isEqualTo(1);
        assertThat(statuses.stream().filter(s -> s == 409).count()).isEqualTo(n - 1);
        assertThat(sellerCount()).isEqualTo(1);
    }

    @Test
    void adminLoginWorksAndCredentialsDoNotCross() throws Exception {
        insertAdmin("founder@example.com");
        postJson("/api/v1/auth/register", registerBody("seller@example.com", "08031234567"))
                .andExpect(status().isCreated());

        postJson("/api/v1/auth/admin/login", """
                {"email":"Founder@Example.com","password":"%s"}""".formatted(PASSWORD))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.profile.email").value("founder@example.com"))
                .andExpect(jsonPath("$.profile.id").isNotEmpty());

        postJson("/api/v1/auth/admin/login", """
                {"email":"seller@example.com","password":"%s"}""".formatted(PASSWORD))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        postJson("/api/v1/auth/login", login("founder@example.com"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void unknownAccountAndWrongPasswordLookIdentical() throws Exception {
        postJson("/api/v1/auth/register", registerBody("real@example.com", "08031234567"))
                .andExpect(status().isCreated());

        String wrong = postJson("/api/v1/auth/login", """
                {"identifier":"real@example.com","password":"wrong-password"}""")
                .andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString();
        String unknown = postJson("/api/v1/auth/login", """
                {"identifier":"nobody@example.com","password":"wrong-password"}""")
                .andExpect(status().isUnauthorized()).andReturn().getResponse().getContentAsString();
        assertThat(wrong).isEqualTo(unknown);
    }

    @Test
    void storedHashIsBcrypt() throws Exception {
        postJson("/api/v1/auth/register", registerBody("hash@example.com", "08031234567"))
                .andExpect(status().isCreated());
        String hash = jdbc.queryForObject("SELECT password_hash FROM sellers", String.class);
        assertThat(hash).startsWith("$2").isNotEqualTo(PASSWORD);
        assertThat(encoder.matches(PASSWORD, hash)).isTrue();
    }

    @Test
    void extraBodyFieldsAreIgnored() throws Exception {
        UUID fakeId = UUID.randomUUID();
        postJson("/api/v1/auth/register", """
                {"id":"%s","role":"ADMIN","createdAt":"2001-01-01T00:00:00Z",
                 "bankName":"Bank","accountNumber":"0123456789","accountName":"Ada",
                 "fullName":"Ada Obi","storeName":"Ada Fabrics","email":"extra@example.com",
                 "whatsappPhone":"08031234567","password":"%s"}""".formatted(fakeId, PASSWORD))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.profile.id").value(org.hamcrest.Matchers.not(fakeId.toString())))
                .andExpect(jsonPath("$.profile.bankName").value(org.hamcrest.Matchers.nullValue()));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM sellers WHERE id = ?", Integer.class, fakeId)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM sellers WHERE bank_name IS NULL AND account_number IS NULL "
                        + "AND account_name IS NULL AND created_at > now() - interval '1 hour'", Integer.class))
                .isEqualTo(1);
        postJson("/api/v1/auth/login", login("extra@example.com")).andExpect(status().isOk());
    }

    @Test
    void invalidBodyAndWrongContentTypeGiveValidationError() throws Exception {
        postJson("/api/v1/auth/register", registerBody("bad-email", "08031234567"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        postJson("/api/v1/auth/register", "{not json")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(post("/api/v1/auth/register"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.TEXT_PLAIN)
                        .content(registerBody("text@example.com", "08031234567")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(sellerCount()).isZero();
    }
}
