package com.kiosq.auth.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.kiosq.auth.dto.SellerAuthResponse;
import com.kiosq.auth.service.GoogleAuthService;
import com.kiosq.auth.service.SellerSessionService;
import com.kiosq.common.StrictJson;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Google sign-in endpoints. The state cookie ties the callback to the browser that started the sign-in. */
@RestController
@RequestMapping("/api/v1/auth/google")
public class GoogleAuthController {

    private static final Logger log = LoggerFactory.getLogger(GoogleAuthController.class);
    private static final String STATE_COOKIE = "kiosq_oauth_state";
    private static final String REF_COOKIE = "kiosq_ref";
    private static final String COOKIE_PATH = "/api/v1/auth/google";

    private final GoogleAuthService google;
    private final SellerSessionService sessions;
    private final String frontendOrigin;

    public GoogleAuthController(GoogleAuthService google, SellerSessionService sessions,
                                @Value("${kiosq.security.frontend-origin:}") String frontendOrigin) {
        this.google = google;
        this.sessions = sessions;
        this.frontendOrigin = frontendOrigin.trim().replaceAll("/+$", "");
    }

    @GetMapping("/start")
    public void start(@RequestParam(value = "ref", required = false) String ref,
                      HttpServletResponse response) throws IOException {
        if (!google.enabled()) {
            response.sendRedirect(failureUrl());
            return;
        }
        String state = google.newState();
        response.addHeader("Set-Cookie", STATE_COOKIE + "=" + state + "; Max-Age=600; Path=" + COOKIE_PATH
                + "; HttpOnly; Secure; SameSite=Lax");
        String cleanRef = com.kiosq.common.SignupSource.clean(ref);
        if (cleanRef != null) {
            response.addHeader("Set-Cookie", REF_COOKIE + "=" + cleanRef + "; Max-Age=600; Path=" + COOKIE_PATH
                    + "; HttpOnly; Secure; SameSite=Lax");
        }
        response.sendRedirect(google.authorizeUrl(state));
    }

    @GetMapping("/callback")
    public void callback(@RequestParam(value = "code", required = false) String code,
                         @RequestParam(value = "state", required = false) String state,
                         HttpServletRequest request, HttpServletResponse response) throws IOException {
        clearStateCookie(response);
        if (code == null || state == null || !sameValue(state, readCookie(request, STATE_COOKIE))) {
            response.sendRedirect(failureUrl());
            return;
        }
        try {
            String oneTime = google.completeLogin(code, readCookie(request, REF_COOKIE));
            response.sendRedirect(frontendOrigin + "/auth/google#code=" + oneTime);
        } catch (RuntimeException e) {
            log.warn("Google sign-in failed: {}", e.getClass().getSimpleName());
            response.sendRedirect(failureUrl());
        }
    }

    @PostMapping(value = "/exchange", consumes = MediaType.APPLICATION_JSON_VALUE)
    public SellerAuthResponse exchange(@RequestBody JsonNode body, HttpServletRequest request,
                                       HttpServletResponse response) {
        String code = body == null ? null : StrictJson.text(body.get("code")).orElse(null);
        SellerAuthResponse result = google.exchange(code);
        sessions.attachCookie(result.profile().id(), request, response);
        return result;
    }

    private String failureUrl() {
        return frontendOrigin + "/login#error=google";
    }

    private static String readCookie(HttpServletRequest request, String name) {
        if (request.getCookies() == null) {
            return null;
        }
        for (Cookie c : request.getCookies()) {
            if (name.equals(c.getName())) {
                return c.getValue();
            }
        }
        return null;
    }

    private static boolean sameValue(String a, String b) {
        return b != null && MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static void clearStateCookie(HttpServletResponse response) {
        response.addHeader("Set-Cookie", STATE_COOKIE + "=; Max-Age=0; Path=" + COOKIE_PATH
                + "; HttpOnly; Secure; SameSite=Lax");
        response.addHeader("Set-Cookie", REF_COOKIE + "=; Max-Age=0; Path=" + COOKIE_PATH
                + "; HttpOnly; Secure; SameSite=Lax");
    }
}
