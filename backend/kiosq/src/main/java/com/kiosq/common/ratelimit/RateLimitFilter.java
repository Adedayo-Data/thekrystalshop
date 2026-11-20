package com.kiosq.common.ratelimit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kiosq.common.ErrorCode;
import com.kiosq.common.ErrorResponse;
import com.kiosq.common.ratelimit.RateLimitService.Decision;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Runs before authentication and body parsing. Never reads the request body. Writes the 429
 * itself because it runs outside controller advice. Not a bean: SecurityConfig adds it.
 */
public class RateLimitFilter extends OncePerRequestFilter {

    private final RateLimitService service;
    private final ObjectMapper mapper;

    public RateLimitFilter(RateLimitService service, ObjectMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        Decision d = service.check(req.getMethod(), req.getRequestURI(), ClientIp.of(req));
        if (d.allowed()) {
            chain.doFilter(req, res);
            return;
        }
        res.setStatus(ErrorCode.RATE_LIMITED.httpStatus());
        res.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(Math.max(1, d.retryAfterSeconds())));
        res.setCharacterEncoding(StandardCharsets.UTF_8.name());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        mapper.writeValue(res.getWriter(),
                ErrorResponse.of(ErrorCode.RATE_LIMITED, "Too many tries, wait a minute."));
    }
}
