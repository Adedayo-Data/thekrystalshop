package com.kiosq.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kiosq.auth.JwtAuthFilter;
import com.kiosq.auth.PrincipalResolver;
import com.kiosq.common.ratelimit.RateLimitFilter;
import com.kiosq.common.ratelimit.RateLimitService;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.CorsFilter;

@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, PrincipalResolver resolver,
            ObjectMapper mapper, @Value("${kiosq.security.jwt-secret:}") String jwtSecret,
            ObjectProvider<RateLimitService> rateLimiter, ObjectProvider<java.time.Clock> clockProvider) throws Exception {
        java.time.Clock clock = clockProvider.getIfAvailable(java.time.Clock::systemUTC);
        http
            .csrf(AbstractHttpConfigurer::disable)
            .httpBasic(AbstractHttpConfigurer::disable)
            .formLogin(AbstractHttpConfigurer::disable)
            .logout(AbstractHttpConfigurer::disable)
            .cors(Customizer.withDefaults())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(a -> a
                .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/products/**").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/stores/*").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/products/*/events").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/contact").permitAll()
                .requestMatchers("/api/v1/orders", "/api/v1/orders/**").permitAll()
                // Signed-in sellers only. These must come before the public auth paths below.
                .requestMatchers("/api/v1/auth/logout-all", "/api/v1/auth/step-up/**").hasRole("SELLER")
                .requestMatchers("/api/v1/auth/**").permitAll()
                .requestMatchers("/api/v1/webhooks/flutterwave").permitAll()
                .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                .requestMatchers("/api/v1/seller/**").hasRole("SELLER")
                .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                .anyRequest().denyAll())
            .exceptionHandling(e -> e
                .authenticationEntryPoint((req, res, ex) ->
                    write(mapper, res, ErrorCode.UNAUTHORIZED, "Authentication is required"))
                .accessDeniedHandler((req, res, ex) ->
                    write(mapper, res, ErrorCode.FORBIDDEN, "You are not allowed to do this")))
            .addFilterBefore(new JwtAuthFilter(jwtSecret, resolver, clock), UsernamePasswordAuthenticationFilter.class);
        // After CorsFilter (so 429s carry CORS headers) and before JwtAuthFilter. Skipped when no limiter bean exists.
        RateLimitService limiter = rateLimiter.getIfAvailable();
        if (limiter != null) {
            http.addFilterAfter(new RateLimitFilter(limiter, mapper), CorsFilter.class);
        }
        return http.build();
    }

    private static void write(ObjectMapper mapper, HttpServletResponse res, ErrorCode code, String message)
            throws IOException {
        res.setStatus(code.httpStatus());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.setCharacterEncoding(StandardCharsets.UTF_8.name());
        mapper.writeValue(res.getWriter(), ErrorResponse.of(code, message));
    }
}
