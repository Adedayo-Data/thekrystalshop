package com.kiosq.auth.service;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * The refresh cookie: HttpOnly (scripts cannot read it), Secure, SameSite=Strict, and limited to the auth paths. There
 * is no Domain attribute, so the browser sends it only to the API host and never to a seller's store on another
 * subdomain.
 */
@Component
public class RefreshCookie {

    public static final String NAME = "kiosq_rt";
    private static final String PATH = "/api/v1/auth";

    private final boolean secure;
    private final Duration maxAge;

    public RefreshCookie(@Value("${kiosq.auth.cookie-secure:true}") boolean secure,
                         @Value("${kiosq.auth.refresh-ttl:P60D}") String refreshTtl) {
        this.secure = secure;
        this.maxAge = Duration.parse(refreshTtl.trim());
    }

    public void set(HttpServletResponse response, String rawToken) {
        response.addHeader(HttpHeaders.SET_COOKIE, build(rawToken, maxAge).toString());
    }

    public void clear(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, build("", Duration.ZERO).toString());
    }

    /** The raw token from the request, or null. */
    public String read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie c : cookies) {
            if (NAME.equals(c.getName())) {
                return c.getValue();
            }
        }
        return null;
    }

    private ResponseCookie build(String value, Duration age) {
        return ResponseCookie.from(NAME, value)
                .httpOnly(true)
                .secure(secure)
                .sameSite("Strict")
                .path(PATH)
                .maxAge(age)
                .build();
    }
}
