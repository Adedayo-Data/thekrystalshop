package com.kiosq.auth;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Validates an HMAC-signed JWT. On success it sets the authentication; on any failure it leaves the
 * request unauthenticated, so protected paths answer 401 through the entry point and public paths
 * are unaffected. Not a Spring bean: SecurityConfig adds it to the chain only.
 */
public class JwtAuthFilter extends OncePerRequestFilter {

    private static final String PREFIX = "Bearer ";

    private final SecretKey key;
    private final PrincipalResolver resolver;
    private final Clock clock;

    public JwtAuthFilter(String jwtSecret, PrincipalResolver resolver) {
        this(jwtSecret, resolver, Clock.systemUTC());
    }

    /** Expiry is checked against the same Clock JwtIssuer uses to stamp iat and exp. */
    public JwtAuthFilter(String jwtSecret, PrincipalResolver resolver, Clock clock) {
        if (jwtSecret == null || jwtSecret.isBlank()) {
            throw new IllegalStateException("JWT_SECRET is missing or empty");
        }
        byte[] bytes = jwtSecret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalStateException("JWT_SECRET must be at least 32 bytes");
        }
        this.key = Keys.hmacShaKeyFor(bytes);
        this.resolver = resolver;
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith(PREFIX)) {
            authenticate(header.substring(PREFIX.length()).trim());
        }
        chain.doFilter(request, response);
    }

    private void authenticate(String token) {
        try {
            Claims claims = Jwts.parser().verifyWith(key)
                    .clock((io.jsonwebtoken.Clock) () -> Date.from(clock.instant())).build().parseSignedClaims(token).getPayload();
            String role = claims.get("role", String.class);
            UUID subject = UUID.fromString(claims.getSubject());
            Optional<Object> principal = resolver.resolve(role, subject);
            if (principal.isPresent()) {
                var auth = new UsernamePasswordAuthenticationToken(principal.get(), null,
                        List.of(new SimpleGrantedAuthority("ROLE_" + role)));
                SecurityContextHolder.getContext().setAuthentication(auth);
            }
        } catch (JwtException | IllegalArgumentException | NullPointerException e) {
            SecurityContextHolder.clearContext();
        }
    }
}
