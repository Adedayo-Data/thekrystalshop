package com.kiosq.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.kiosq.common.CorsConfig;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

/**
 * CORS allows only the configured frontend origin. No Docker needed.
 * **Validates: Requirements 15.6**
 */
class CorsPolicyTest {

    private static final String ALLOWED = "https://app.usekiosq.shop";

    private static MockHttpServletResponse call(String configuredOrigin, String requestOrigin, boolean preflight)
            throws Exception {
        CorsConfigurationSource source = new CorsConfig().corsConfigurationSource(configuredOrigin);
        MockHttpServletRequest request = new MockHttpServletRequest(preflight ? "OPTIONS" : "GET", "/api/v1/orders");
        request.addHeader("Origin", requestOrigin);
        if (preflight) {
            request.addHeader("Access-Control-Request-Method", "POST");
            request.addHeader("Access-Control-Request-Headers", "Content-Type");
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        new CorsFilter(source).doFilter(request, response, (req, res) -> { });
        return response;
    }

    @Test
    void allowedOriginGetsCorsHeaders() throws Exception {
        MockHttpServletResponse simple = call(ALLOWED, ALLOWED, false);
        assertThat(simple.getHeader("Access-Control-Allow-Origin")).isEqualTo(ALLOWED);
        MockHttpServletResponse preflight = call(ALLOWED, ALLOWED, true);
        assertThat(preflight.getStatus()).isEqualTo(HttpServletResponse.SC_OK);
        assertThat(preflight.getHeader("Access-Control-Allow-Origin")).isEqualTo(ALLOWED);
        assertThat(preflight.getHeader("Access-Control-Allow-Methods")).contains("POST");
    }

    @Test
    void otherOriginsGetNoCorsHeaders() throws Exception {
        for (String other : new String[] {"https://evil.example", "http://app.usekiosq.shop",
            "https://app.usekiosq.shop.evil.example"}) {
            MockHttpServletResponse simple = call(ALLOWED, other, false);
            assertThat(simple.getHeader("Access-Control-Allow-Origin")).as(other).isNull();
            MockHttpServletResponse preflight = call(ALLOWED, other, true);
            assertThat(preflight.getHeader("Access-Control-Allow-Origin")).as(other).isNull();
            assertThat(preflight.getStatus()).as(other).isEqualTo(HttpServletResponse.SC_FORBIDDEN);
        }
    }

    @Test
    void blankConfiguredOriginAllowsNoOrigin() throws Exception {
        assertThat(call("", ALLOWED, false).getHeader("Access-Control-Allow-Origin")).isNull();
    }

    @Test
    void wildcardIsNeverConfigured() {
        var config = new CorsConfig().corsConfigurationSource(ALLOWED)
                .getCorsConfiguration(new MockHttpServletRequest("GET", "/api/v1/orders"));
        assertThat(config.getAllowedOrigins()).containsExactly(ALLOWED);
    }
}
