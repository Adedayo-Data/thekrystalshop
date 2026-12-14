package com.kiosq.common;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * CORS allows only the configured frontend origin. Blank means no origin is allowed. Credentials are allowed for that
 * one origin so the browser can send the refresh cookie.
 */
@Configuration
public class CorsConfig {

    @Bean
    public CorsConfigurationSource corsConfigurationSource(
            @Value("${kiosq.security.frontend-origin:}") String frontendOrigin) {
        CorsConfiguration config = new CorsConfiguration();
        String origin = frontendOrigin == null ? "" : frontendOrigin.trim();
        config.setAllowedOrigins(origin.isEmpty() ? List.of() : List.of(origin));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Order-Token", "X-Step-Up-Token"));
        // Credentials are needed for the HttpOnly refresh cookie. This is safe only because the origin list above is
        // exact (never "*" or a pattern), so a cookie is never sent to or accepted from another website.
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
