package com.kiosq.seller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kiosq.support.AbstractPostgresIT;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Seller profile through MockMvc, the real security chain and PostgreSQL. Needs Docker.
 *
 * <p>Validates: Requirements 5.1, 5.2, 5.4, 5.5, 5.6, 5.7, 5.11
 */
@AutoConfigureMockMvc
class SellerProfileIT extends AbstractPostgresIT {

    private static final String PASSWORD = "S3cret-Passw0rd!";
    private static final String PATH = "/api/v1/seller/profile";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired ObjectMapper json;
    @Autowired com.kiosq.auth.service.StepUpTokenService stepUpTokens;

    private String register(String email, String phone) throws Exception {
        return register(email, phone, "Ada Fabrics");
    }

    /** Store names become unique store addresses (V4), so two sellers in one test need different names. */
    private String register(String email, String phone, String storeName) throws Exception {
        String body = """
                {"fullName":"Ada Obi","storeName":"%s","email":"%s","whatsappPhone":"%s","password":"%s"}
                """.formatted(storeName, email, phone, PASSWORD);
        String res = mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(res).get("token").asText();
    }

    /** Sends the update with a valid step-up pass, as the app does after the seller types the emailed code. */
    private ResultActions putProfile(String token, String body) throws Exception {
        return putProfileWithPass(token, body, passFor(token));
    }

    private ResultActions putProfileWithPass(String token, String body, String pass) throws Exception {
        var request = put(PATH).header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(body);
        if (pass != null) {
            request.header("X-Step-Up-Token", pass);
        }
        return mvc.perform(request);
    }

    /** A step-up pass for the seller the access token belongs to. */
    private String passFor(String accessToken) throws Exception {
        String payload = new String(java.util.Base64.getUrlDecoder().decode(accessToken.split("\\.")[1]),
                java.nio.charset.StandardCharsets.UTF_8);
        return stepUpTokens.issue(UUID.fromString(json.readTree(payload).get("sub").asText())).token();
    }

    private static String profileBody(String phone, String bankFields) {
        return "{\"fullName\":\"Ada Okoro\",\"storeName\":\"New Store\",\"whatsappPhone\":\"" + phone + "\""
                + (bankFields.isEmpty() ? "" : "," + bankFields) + "}";
    }

    private static final String BANK =
            "\"bankName\":\"GTBank\",\"accountNumber\":\"0123456789\",\"accountName\":\"Ada Okoro\"";

    private Map<String, Object> row(String email) {
        return jdbc.queryForMap("SELECT * FROM sellers WHERE email = ?", email);
    }

    @Test
    void getReturnsNullBankFields() throws Exception {
        String token = register("get@example.com", "08031234567");
        mvc.perform(get(PATH).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("get@example.com"))
                .andExpect(jsonPath("$.storeName").value("Ada Fabrics"))
                .andExpect(jsonPath("$.bankName").value(nullValue()))
                .andExpect(jsonPath("$.accountNumber").value(nullValue()))
                .andExpect(jsonPath("$.accountName").value(nullValue()))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    @Test
    void putSetsThenClearsBankDetails() throws Exception {
        String token = register("bank@example.com", "08031234567");
        putProfile(token, profileBody("0803 123 4567", BANK))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fullName").value("Ada Okoro"))
                .andExpect(jsonPath("$.storeName").value("New Store"))
                .andExpect(jsonPath("$.bankName").value("GTBank"))
                .andExpect(jsonPath("$.accountNumber").value("0123456789"))
                .andExpect(jsonPath("$.accountName").value("Ada Okoro"));
        assertThat(row("bank@example.com").get("account_number")).isEqualTo("0123456789");

        putProfile(token, profileBody("08031234567", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bankName").value(nullValue()))
                .andExpect(jsonPath("$.accountNumber").value(nullValue()));
        Map<String, Object> r = row("bank@example.com");
        assertThat(r.get("bank_name")).isNull();
        assertThat(r.get("account_number")).isNull();
        assertThat(r.get("account_name")).isNull();
    }

    @Test
    void partialOrInvalidBankDetailsAreRejectedAndSellerUnchanged() throws Exception {
        String token = register("partial@example.com", "08031234567");
        Map<String, Object> before = row("partial@example.com");
        for (String bad : List.of(
                "\"bankName\":\"GTBank\"",
                "\"bankName\":\"GTBank\",\"accountNumber\":\"0123456789\"",
                "\"bankName\":\"GTBank\",\"accountNumber\":\"12345\",\"accountName\":\"Ada\"")) {
            putProfile(token, profileBody("08031234567", bad))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        assertThat(row("partial@example.com")).isEqualTo(before);
    }

    @Test
    void duplicatePhoneIsConflictAndSellerUnchanged() throws Exception {
        register("other@example.com", "08039999999", "Other Store");
        String token = register("mine@example.com", "08031234567");
        Map<String, Object> before = row("mine@example.com");
        putProfile(token, profileBody("0803-999-9999", BANK))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"))
                .andExpect(jsonPath("$.message").value(containsString("whatsappPhone")));
        assertThat(row("mine@example.com")).isEqualTo(before);
    }

    @Test
    void extraFieldsAreIgnored() throws Exception {
        String token = register("extra@example.com", "08031234567");
        Map<String, Object> before = row("extra@example.com");
        UUID fakeId = UUID.randomUUID();
        putProfile(token, profileBody("08031234567", BANK + ",\"email\":\"evil@example.com\",\"password\":\"x\","
                + "\"id\":\"" + fakeId + "\",\"createdAt\":\"2001-01-01T00:00:00Z\""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("extra@example.com"))
                .andExpect(jsonPath("$.id").value(before.get("id").toString()))
                .andExpect(jsonPath("$.storeName").value("New Store"));
        Map<String, Object> after = row("extra@example.com");
        assertThat(after.get("password_hash")).isEqualTo(before.get("password_hash"));
        assertThat(after.get("created_at")).isEqualTo(before.get("created_at"));
        assertThat(after.get("id")).isEqualTo(before.get("id"));
    }

    @Test
    void missingOrInvalidTokenIs401() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content(profileBody("08031234567", "")))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(PATH).header("Authorization", "Bearer not.a.jwt")).andExpect(status().isUnauthorized());
    }

    @Test
    void adminTokenIs403AndChangesNothing() throws Exception {
        register("victim@example.com", "08031234567");
        Map<String, Object> before = row("victim@example.com");
        jdbc.update("INSERT INTO admins (id, email, password_hash) VALUES (?, ?, ?)",
                UUID.randomUUID(), "founder@example.com", encoder.encode(PASSWORD));
        String res = mvc.perform(post("/api/v1/auth/admin/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"founder@example.com\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode node = json.readTree(res);
        String adminToken = node.get("token").asText();

        mvc.perform(get(PATH).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        putProfile(adminToken, profileBody("08031234567", BANK))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        assertThat(row("victim@example.com")).isEqualTo(before);
    }
}
