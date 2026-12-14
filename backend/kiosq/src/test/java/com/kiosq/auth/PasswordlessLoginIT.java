package com.kiosq.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kiosq.auth.entity.LoginCode.Purpose;
import com.kiosq.auth.service.RefreshTokenService;
import com.kiosq.auth.service.StepUpTokenService;
import com.kiosq.support.AbstractPostgresIT;
import com.kiosq.support.CapturingLoginCodeSender;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Sign-in with an emailed code, refresh cookie rotation, sign-out and the step-up pass for bank details, through
 * MockMvc, the real security chain and PostgreSQL. Needs Docker.
 */
@AutoConfigureMockMvc
class PasswordlessLoginIT extends AbstractPostgresIT {

    private static final String ORIGIN = "http://localhost:5173";
    private static final String BANK =
            "\"bankName\":\"GTBank\",\"accountNumber\":\"0123456789\",\"accountName\":\"Ada Okoro\"";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired CapturingLoginCodeSender mailbox;
    @Autowired StepUpTokenService stepUpTokens;

    @BeforeEach
    void emptyMailbox() {
        mailbox.clear();
    }

    // ---- helpers ----

    private ResultActions requestCode(String email) throws Exception {
        return mvc.perform(post("/api/v1/auth/otp/request").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\"}"));
    }

    private ResultActions verify(String email, String code) throws Exception {
        return mvc.perform(post("/api/v1/auth/otp/verify").contentType(MediaType.APPLICATION_JSON)
                .header("Origin", ORIGIN).content("{\"email\":\"" + email + "\",\"code\":\"" + code + "\"}"));
    }

    private String latestCode(String email) {
        String code = mailbox.latest(email, Purpose.LOGIN);
        assertThat(code).as("a code was emailed").isNotNull();
        return code;
    }

    /** The result of a successful sign-in. */
    private record Session(String accessToken, String refreshCookie) {
    }

    private Session signIn(String email) throws Exception {
        requestCode(email).andExpect(status().isAccepted());
        MvcResult result = verify(email, latestCode(email)).andExpect(status().isOk()).andReturn();
        return new Session(json.readTree(result.getResponse().getContentAsString()).get("token").asText(),
                cookieValue(result));
    }

    private static String setCookieHeader(MvcResult result) {
        return result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
                .filter(h -> h.startsWith("kiosq_rt=")).findFirst().orElse(null);
    }

    private static String cookieValue(MvcResult result) {
        String header = setCookieHeader(result);
        assertThat(header).as("refresh cookie is set").isNotNull();
        return header.substring("kiosq_rt=".length(), header.indexOf(';'));
    }

    private ResultActions refresh(String cookie, String origin) throws Exception {
        MockHttpServletRequestBuilder request = post("/api/v1/auth/refresh");
        if (cookie != null) {
            request.cookie(new Cookie("kiosq_rt", cookie));
        }
        if (origin != null) {
            request.header("Origin", origin);
        }
        return mvc.perform(request);
    }

    private int sellerCount() {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM sellers", Integer.class);
        return n == null ? 0 : n;
    }

    private UUID sellerId(String email) {
        return jdbc.queryForObject("SELECT id FROM sellers WHERE email = ?", UUID.class, email);
    }

    private ResultActions putProfile(String accessToken, String bank, String pass) throws Exception {
        MockHttpServletRequestBuilder request = put("/api/v1/seller/profile")
                .header("Authorization", "Bearer " + accessToken).contentType(MediaType.APPLICATION_JSON)
                .content("{\"fullName\":\"Ada Okoro\",\"storeName\":\"Ada Store\",\"whatsappPhone\":\"08031234567\""
                        + (bank.isEmpty() ? "" : "," + bank) + "}");
        if (pass != null) {
            request.header("X-Step-Up-Token", pass);
        }
        return mvc.perform(request);
    }

    // ---- sign-in with a code ----

    @Test
    void newEmailBecomesASellerOnlyAfterTheCorrectCode() throws Exception {
        requestCode("new@example.com").andExpect(status().isAccepted());
        assertThat(sellerCount()).as("asking for a code creates nobody").isZero();

        String right = latestCode("new@example.com");
        String wrong = right.equals("000000") ? "000001" : "000000";
        verify("new@example.com", wrong).andExpect(status().isUnauthorized());
        assertThat(sellerCount()).as("a wrong code creates nobody").isZero();

        MvcResult ok = verify("new@example.com", right).andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.email").value("new@example.com"))
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.expiresAt").isNotEmpty()).andReturn();
        assertThat(sellerCount()).isEqualTo(1);

        String cookie = setCookieHeader(ok);
        assertThat(cookie).contains("HttpOnly").contains("Secure").contains("SameSite=Strict")
                .contains("Path=/api/v1/auth").contains("Max-Age=5184000").doesNotContain("Domain");
    }

    @Test
    void knownAndUnknownEmailsGetTheSameAnswer() throws Exception {
        signIn("known@example.com");
        mailbox.clear();
        String known = requestCode("known@example.com").andExpect(status().isAccepted()).andReturn()
                .getResponse().getContentAsString();
        String unknown = requestCode("stranger@example.com").andExpect(status().isAccepted()).andReturn()
                .getResponse().getContentAsString();
        assertThat(known).isEqualTo(unknown).isEqualTo("{}");
    }

    @Test
    void anExistingSellerSignsInWithoutAnotherRowBeingCreated() throws Exception {
        signIn("again@example.com");
        mailbox.clear();
        clock.advance(Duration.ofMinutes(2));
        signIn("again@example.com");
        assertThat(sellerCount()).isEqualTo(1);
    }

    @Test
    void emailCaseAndSpacesDoNotMatter() throws Exception {
        signIn("case@example.com");
        clock.advance(Duration.ofMinutes(2));
        requestCode("  CASE@Example.com ").andExpect(status().isAccepted());
        verify("Case@EXAMPLE.com", latestCode("case@example.com")).andExpect(status().isOk());
        assertThat(sellerCount()).isEqualTo(1);
    }

    @Test
    void aCodeWorksOnlyOnce() throws Exception {
        requestCode("once@example.com");
        String code = latestCode("once@example.com");
        verify("once@example.com", code).andExpect(status().isOk());
        verify("once@example.com", code).andExpect(status().isUnauthorized());
    }

    @Test
    void fiveWrongGuessesBurnTheCode() throws Exception {
        requestCode("burn@example.com");
        String right = latestCode("burn@example.com");
        String wrong = right.equals("000000") ? "000001" : "000000";
        for (int i = 0; i < 5; i++) {
            verify("burn@example.com", wrong).andExpect(status().isUnauthorized());
        }
        verify("burn@example.com", right).andExpect(status().isUnauthorized());
        assertThat(sellerCount()).isZero();
    }

    @Test
    void aCodeExpiresAfterTenMinutes() throws Exception {
        requestCode("late@example.com");
        String code = latestCode("late@example.com");
        clock.advance(Duration.ofMinutes(10).plusSeconds(1));
        verify("late@example.com", code).andExpect(status().isUnauthorized());
    }

    @Test
    void aCodeFromOneAddressDoesNotWorkForAnother() throws Exception {
        requestCode("a@example.com");
        requestCode("b@example.com");
        verify("b@example.com", latestCode("a@example.com")).andExpect(status().isUnauthorized());
    }

    @Test
    void theCodeIsNotStoredInPlainText() throws Exception {
        requestCode("plain@example.com");
        String code = latestCode("plain@example.com");
        String stored = jdbc.queryForObject(
                "SELECT code_hmac FROM login_codes WHERE email_lower = 'plain@example.com'", String.class);
        assertThat(stored).hasSize(64).doesNotContain(code);
    }

    @Test
    void aSecondRequestWithinAMinuteSendsNothingButAnswersTheSame() throws Exception {
        requestCode("fast@example.com").andExpect(status().isAccepted());
        assertThat(mailbox.sentCount()).isEqualTo(1);
        clock.advance(Duration.ofSeconds(30));
        requestCode("fast@example.com").andExpect(status().isAccepted());
        assertThat(mailbox.sentCount()).as("cooldown").isEqualTo(1);
        clock.advance(Duration.ofSeconds(31));
        requestCode("fast@example.com").andExpect(status().isAccepted());
        assertThat(mailbox.sentCount()).isEqualTo(2);
    }

    @Test
    void atMostFiveCodesAreSentPerHourPerAddress() throws Exception {
        for (int i = 0; i < 8; i++) {
            requestCode("many@example.com").andExpect(status().isAccepted());
            clock.advance(Duration.ofSeconds(61));
        }
        assertThat(mailbox.sentCount()).isEqualTo(5);
        clock.advance(Duration.ofHours(1));
        requestCode("many@example.com").andExpect(status().isAccepted());
        assertThat(mailbox.sentCount()).as("a new hour starts a new window").isEqualTo(6);
    }

    @Test
    void aBadEmailIsRejectedAsMalformed() throws Exception {
        requestCode("not-an-email").andExpect(status().isBadRequest());
    }

    // ---- refresh, logout ----

    @Test
    void refreshRotatesTheCookieAndIssuesAWorkingAccessToken() throws Exception {
        Session first = signIn("rotate@example.com");
        clock.advance(Duration.ofMinutes(20));

        MvcResult refreshed = refresh(first.refreshCookie(), ORIGIN).andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.email").value("rotate@example.com")).andReturn();
        String newCookie = cookieValue(refreshed);
        String newAccess = json.readTree(refreshed.getResponse().getContentAsString()).get("token").asText();
        assertThat(newCookie).isNotEqualTo(first.refreshCookie());

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/v1/seller/profile").header("Authorization", "Bearer " + newAccess))
                .andExpect(status().isOk());
        // The access token from before has expired (15 minutes).
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/v1/seller/profile").header("Authorization", "Bearer " + first.accessToken()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void refreshNeedsTheFrontendOrigin() throws Exception {
        Session s = signIn("origin@example.com");
        refresh(s.refreshCookie(), null).andExpect(status().isForbidden());
        refresh(s.refreshCookie(), "https://evil.example").andExpect(status().isForbidden());
        refresh(s.refreshCookie(), ORIGIN).andExpect(status().isOk());
    }

    @Test
    void refreshWithoutOrWithAnUnknownCookieIsRejectedAndClearsTheCookie() throws Exception {
        MvcResult none = refresh(null, ORIGIN).andExpect(status().isUnauthorized()).andReturn();
        assertThat(setCookieHeader(none)).contains("Max-Age=0");
        refresh("not-a-real-token", ORIGIN).andExpect(status().isUnauthorized());
    }

    @Test
    void anOldCookieReplayedAfterTheGraceWindowRevokesTheWholeChain() throws Exception {
        Session first = signIn("theft@example.com");
        MvcResult second = refresh(first.refreshCookie(), ORIGIN).andExpect(status().isOk()).andReturn();
        String newest = cookieValue(second);

        clock.advance(RefreshTokenService.REUSE_GRACE.plusSeconds(1));
        refresh(first.refreshCookie(), ORIGIN).andExpect(status().isUnauthorized());
        // The thief's replay also killed the legitimate newest token.
        refresh(newest, ORIGIN).andExpect(status().isUnauthorized());
    }

    @Test
    void anOldCookieReplayedWithinTheGraceWindowIsTreatedAsALostResponse() throws Exception {
        Session first = signIn("lost@example.com");
        refresh(first.refreshCookie(), ORIGIN).andExpect(status().isOk());
        clock.advance(Duration.ofSeconds(10));
        MvcResult again = refresh(first.refreshCookie(), ORIGIN).andExpect(status().isOk()).andReturn();
        refresh(cookieValue(again), ORIGIN).andExpect(status().isOk());
    }

    @Test
    void aRefreshCookieStopsWorkingAfterSixtyDaysButSlidesWhileInUse() throws Exception {
        Session s = signIn("slide@example.com");
        String cookie = s.refreshCookie();
        for (int i = 0; i < 3; i++) {
            clock.advance(Duration.ofDays(30));
            MvcResult r = refresh(cookie, ORIGIN).andExpect(status().isOk()).andReturn();
            cookie = cookieValue(r);
        }
        clock.advance(Duration.ofDays(61));
        refresh(cookie, ORIGIN).andExpect(status().isUnauthorized());
    }

    @Test
    void logoutRevokesTheCookieAndCanBeRepeated() throws Exception {
        Session s = signIn("bye@example.com");
        MvcResult out = mvc.perform(post("/api/v1/auth/logout").header("Origin", ORIGIN)
                .cookie(new Cookie("kiosq_rt", s.refreshCookie()))).andExpect(status().isNoContent()).andReturn();
        assertThat(setCookieHeader(out)).contains("Max-Age=0");
        refresh(s.refreshCookie(), ORIGIN).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/logout").header("Origin", ORIGIN)
                .cookie(new Cookie("kiosq_rt", s.refreshCookie()))).andExpect(status().isNoContent());
    }

    @Test
    void logoutAllEndsEveryDevice() throws Exception {
        Session phone = signIn("all@example.com");
        clock.advance(Duration.ofMinutes(2));
        Session laptop = signIn("all@example.com");

        mvc.perform(post("/api/v1/auth/logout-all")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/logout-all").header("Authorization", "Bearer " + phone.accessToken()))
                .andExpect(status().isNoContent());

        refresh(phone.refreshCookie(), ORIGIN).andExpect(status().isUnauthorized());
        refresh(laptop.refreshCookie(), ORIGIN).andExpect(status().isUnauthorized());
    }

    // ---- step-up for bank details ----

    @Test
    void changingBankDetailsNeedsAFreshCode() throws Exception {
        Session s = signIn("bank@example.com");

        putProfile(s.accessToken(), BANK, null).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STEP_UP_REQUIRED"));

        mvc.perform(post("/api/v1/auth/step-up/request").header("Authorization", "Bearer " + s.accessToken()))
                .andExpect(status().isAccepted());
        String code = mailbox.latest("bank@example.com", Purpose.STEP_UP);
        assertThat(code).isNotNull();

        String body = mvc.perform(post("/api/v1/auth/step-up/verify")
                        .header("Authorization", "Bearer " + s.accessToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + code + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.stepUpToken").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        String pass = json.readTree(body).get("stepUpToken").asText();

        putProfile(s.accessToken(), BANK, pass).andExpect(status().isOk())
                .andExpect(jsonPath("$.bankName").value("GTBank"));

        // An audit row records the change, with the bank name but never the account number.
        String details = jdbc.queryForObject(
                "SELECT details::text FROM audit_entries WHERE action = 'BANK_DETAILS_CHANGED'", String.class);
        assertThat(details).contains("GTBank").doesNotContain("0123456789");
    }

    @Test
    void savingTheSameBankDetailsAgainNeedsNoPass() throws Exception {
        Session s = signIn("same@example.com");
        String pass = stepUpTokens.issue(sellerId("same@example.com")).token();
        putProfile(s.accessToken(), BANK, pass).andExpect(status().isOk());
        putProfile(s.accessToken(), BANK, null).andExpect(status().isOk());
    }

    @Test
    void clearingBankDetailsAlsoNeedsAPass() throws Exception {
        Session s = signIn("clear@example.com");
        String pass = stepUpTokens.issue(sellerId("clear@example.com")).token();
        putProfile(s.accessToken(), BANK, pass).andExpect(status().isOk());
        putProfile(s.accessToken(), "", null).andExpect(status().isForbidden());
        putProfile(s.accessToken(), "", pass).andExpect(status().isOk());
    }

    @Test
    void otherProfileChangesNeedNoPass() throws Exception {
        Session s = signIn("plainedit@example.com");
        putProfile(s.accessToken(), "", null).andExpect(status().isOk());
    }

    @Test
    void aPassIsRejectedWhenItBelongsToAnotherSellerOrIsNotAPass() throws Exception {
        Session mine = signIn("mine@example.com");
        signIn("theirs@example.com");
        String theirPass = stepUpTokens.issue(sellerId("theirs@example.com")).token();
        putProfile(mine.accessToken(), BANK, theirPass).andExpect(status().isForbidden());

        // A normal access token is not a pass.
        putProfile(mine.accessToken(), BANK, mine.accessToken()).andExpect(status().isForbidden());
        putProfile(mine.accessToken(), BANK, "garbage").andExpect(status().isForbidden());
    }

    @Test
    void aPassExpiresAfterFiveMinutes() throws Exception {
        Session s = signIn("expiring@example.com");
        String pass = stepUpTokens.issue(sellerId("expiring@example.com")).token();
        // The access token lasts 15 minutes, so it is still valid when the 5 minute pass has run out.
        clock.advance(StepUpTokenService.TTL.plusSeconds(1));
        putProfile(s.accessToken(), BANK, pass).andExpect(status().isForbidden());
    }

    @Test
    void aPassCannotBeUsedAsALoginToken() throws Exception {
        signIn("notlogin@example.com");
        String pass = stepUpTokens.issue(sellerId("notlogin@example.com")).token();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/v1/seller/profile").header("Authorization", "Bearer " + pass))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void stepUpEndpointsNeedASignedInSeller() throws Exception {
        mvc.perform(post("/api/v1/auth/step-up/request")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/step-up/verify").contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"123456\"}")).andExpect(status().isUnauthorized());
    }

    @Test
    void aWrongStepUpCodeIsRejected() throws Exception {
        Session s = signIn("wrongstep@example.com");
        mvc.perform(post("/api/v1/auth/step-up/request").header("Authorization", "Bearer " + s.accessToken()))
                .andExpect(status().isAccepted());
        String right = mailbox.latest("wrongstep@example.com", Purpose.STEP_UP);
        String wrong = right.equals("000000") ? "000001" : "000000";
        mvc.perform(post("/api/v1/auth/step-up/verify").header("Authorization", "Bearer " + s.accessToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + wrong + "\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aSignInCodeIsNotAcceptedAsAStepUpCode() throws Exception {
        Session s = signIn("purpose@example.com");
        clock.advance(Duration.ofMinutes(2));
        requestCode("purpose@example.com");
        String loginCode = latestCode("purpose@example.com");
        mvc.perform(post("/api/v1/auth/step-up/verify").header("Authorization", "Bearer " + s.accessToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + loginCode + "\"}"))
                .andExpect(status().isUnauthorized());
    }
}
