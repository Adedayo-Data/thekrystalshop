package com.kiosq.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kiosq.auth.AdminPrincipal;
import com.kiosq.auth.PrincipalResolver;
import com.kiosq.auth.SellerPrincipal;
import com.kiosq.auth.entity.Admin;
import com.kiosq.auth.repository.AdminRepository;
import com.kiosq.common.SecurityConfig;
import com.kiosq.seller.entity.Seller;
import com.kiosq.seller.repository.SellerRepository;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.support.TestPropertySourceUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

// Feature: 02-mvp-auth-catalog, Property 6: Issued JWTs are accepted by the existing filter with the right role only
/**
 * **Validates: Requirements 2.7, 2.8, 2.9, 13.5**
 * Runs the real SecurityConfig, JwtAuthFilter and PrincipalResolver against in-memory repositories.
 */
class JwtIssuerPropertyTest {

    private static final String SECRET = "test-secret-test-secret-test-secret-123456";
    private static final Set<UUID> SELLER_IDS = ConcurrentHashMap.newKeySet();
    private static final Set<UUID> ADMIN_IDS = ConcurrentHashMap.newKeySet();
    private static final MockMvc MVC = buildMvc();

    @RestController
    static class ProbeController {
        @GetMapping("/api/v1/admin/probe")
        String adminGet(@AuthenticationPrincipal AdminPrincipal admin) {
            return admin.id().toString();
        }

        @GetMapping("/api/v1/seller/probe")
        String sellerGet(@AuthenticationPrincipal SellerPrincipal seller) {
            return seller.id().toString();
        }
    }

    @Configuration
    @EnableWebSecurity
    @EnableWebMvc
    @Import({SecurityConfig.class, ProbeController.class})
    static class TestConfig {
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper().findAndRegisterModules();
        }

        @Bean
        PrincipalResolver principalResolver() {
            SellerRepository sellers = mock(SellerRepository.class);
            when(sellers.findById(any())).thenAnswer(inv -> {
                UUID id = inv.getArgument(0);
                return SELLER_IDS.contains(id)
                        ? Optional.of(new Seller(id, "s@x.com", "h", "Shop")) : Optional.empty();
            });
            AdminRepository admins = mock(AdminRepository.class);
            when(admins.findById(any())).thenAnswer(inv -> {
                UUID id = inv.getArgument(0);
                return ADMIN_IDS.contains(id)
                        ? Optional.of(new Admin(id, "a@x.com", "h")) : Optional.empty();
            });
            return new PrincipalResolver(sellers, admins);
        }
    }

    private static MockMvc buildMvc() {
        AnnotationConfigWebApplicationContext ctx = new AnnotationConfigWebApplicationContext();
        ctx.setServletContext(new MockServletContext());
        TestPropertySourceUtils.addInlinedPropertiesToEnvironment(ctx,
                "kiosq.security.jwt-secret=" + SECRET);
        ctx.register(TestConfig.class);
        ctx.refresh();
        FilterChainProxy chain = ctx.getBean("springSecurityFilterChain", FilterChainProxy.class);
        return MockMvcBuilders.webAppContextSetup(ctx).addFilters(chain).build();
    }

    private static JwtIssuer issuer(Duration sellerTtl, Duration adminTtl, Clock clock) {
        return new JwtIssuer(SECRET, sellerTtl.toString(), adminTtl.toString(), clock);
    }

    private static Clock nowClock() {
        return Clock.fixed(Instant.now().truncatedTo(ChronoUnit.SECONDS), java.time.ZoneOffset.UTC);
    }

    private static Claims parse(String token) {
        return Jwts.parser().verifyWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)))
                .build().parseSignedClaims(token).getPayload();
    }

    private static int status(String path, String token) throws Exception {
        return MVC.perform(get(path).header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getStatus();
    }

    @Provide
    Arbitrary<UUID> uuids() {
        return Arbitraries.create(UUID::randomUUID);
    }

    /** Whole-second TTLs from 1 minute to 2 days, so a fresh token is not yet expired. */
    @Provide
    Arbitrary<Duration> ttls() {
        return Arbitraries.longs().between(60, 172_800).map(Duration::ofSeconds);
    }

    @Provide
    Arbitrary<JwtIssuer.Role> roles() {
        return Arbitraries.of(JwtIssuer.Role.class);
    }

    @Property(tries = 100)
    void claimsCarrySubjectRoleAndTtl(@ForAll("uuids") UUID id, @ForAll("roles") JwtIssuer.Role role,
            @ForAll("ttls") Duration sellerTtl, @ForAll("ttls") Duration adminTtl) {
        JwtIssuer issuer = issuer(sellerTtl, adminTtl, nowClock());
        Claims claims = parse(issuer.issue(id, role));
        Duration expected = role == JwtIssuer.Role.ADMIN ? adminTtl : sellerTtl;
        assertThat(claims.getSubject()).isEqualTo(id.toString());
        assertThat(claims.get("role", String.class)).isEqualTo(role.name());
        assertThat(Duration.between(claims.getIssuedAt().toInstant(), claims.getExpiration().toInstant()))
                .isEqualTo(expected);
    }

    @Property(tries = 60)
    void filterAuthenticatesIssuedTokenWithMatchingPrincipal(@ForAll("roles") JwtIssuer.Role role,
            @ForAll("ttls") Duration ttl) throws Exception {
        UUID id = UUID.randomUUID();
        (role == JwtIssuer.Role.ADMIN ? ADMIN_IDS : SELLER_IDS).add(id);
        String token = issuer(ttl, ttl, nowClock()).issue(id, role);
        String path = role == JwtIssuer.Role.ADMIN ? "/api/v1/admin/probe" : "/api/v1/seller/probe";
        var result = MVC.perform(get(path).header("Authorization", "Bearer " + token)).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(result.getResponse().getContentAsString()).isEqualTo(id.toString());
    }

    @Property(tries = 60)
    void sellerTokenIsForbiddenOnAdminPathAndAdminTokenOnSellerPath(@ForAll("ttls") Duration ttl)
            throws Exception {
        UUID seller = UUID.randomUUID();
        UUID admin = UUID.randomUUID();
        SELLER_IDS.add(seller);
        ADMIN_IDS.add(admin);
        JwtIssuer issuer = issuer(ttl, ttl, nowClock());
        assertThat(status("/api/v1/admin/probe", issuer.issue(seller, JwtIssuer.Role.SELLER))).isEqualTo(403);
        assertThat(status("/api/v1/seller/probe", issuer.issue(admin, JwtIssuer.Role.ADMIN))).isEqualTo(403);
    }

    @Property(tries = 60)
    void expiredTokenIsUnauthorized(@ForAll("roles") JwtIssuer.Role role,
            @ForAll("ttls") Duration ttl) throws Exception {
        UUID id = UUID.randomUUID();
        (role == JwtIssuer.Role.ADMIN ? ADMIN_IDS : SELLER_IDS).add(id);
        // Issued 3 days ago with a TTL of at most 2 days, so it expired at least a day ago.
        Clock past = Clock.fixed(Instant.now().minus(Duration.ofDays(3)).truncatedTo(ChronoUnit.SECONDS),
                java.time.ZoneOffset.UTC);
        String token = issuer(ttl, ttl, past).issue(id, role);
        String path = role == JwtIssuer.Role.ADMIN ? "/api/v1/admin/probe" : "/api/v1/seller/probe";
        assertThat(status(path, token)).isEqualTo(401);
    }

    @Provide
    Arbitrary<String> validTtlStrings() {
        Arbitrary<String> seconds = Arbitraries.longs().between(1, 1_000_000).map(n -> "PT" + n + "S");
        Arbitrary<String> minutes = Arbitraries.longs().between(1, 100_000).map(n -> "PT" + n + "M");
        Arbitrary<String> hours = Arbitraries.longs().between(1, 10_000).map(n -> "PT" + n + "H");
        Arbitrary<String> days = Arbitraries.longs().between(1, 1_000).map(n -> "P" + n + "D");
        Arbitrary<String> mixed = Combinators.combine(
                Arbitraries.integers().between(0, 5), Arbitraries.integers().between(1, 59))
                .as((h, m) -> "PT" + h + "H" + m + "M");
        return Arbitraries.oneOf(seconds, minutes, hours, days, mixed);
    }

    @Provide
    Arbitrary<String> invalidTtlStrings() {
        Arbitrary<String> zero = Arbitraries.of("PT0S", "P0D", "PT0M", "PT0H0M");
        Arbitrary<String> negative = Arbitraries.longs().between(1, 1_000_000).map(n -> "-PT" + n + "S");
        Arbitrary<String> negativeComponent = Arbitraries.longs().between(1, 1_000_000)
                .map(n -> "PT-" + n + "S");
        Arbitrary<String> garbage = Arbitraries.strings().withCharRange('a', 'z').numeric()
                .ofMinLength(6).ofMaxLength(20).map(s -> "zq" + s);
        Arbitrary<String> blank = Arbitraries.of("", "   ", "\t");
        return Arbitraries.oneOf(zero, negative, negativeComponent, garbage, blank);
    }

    @Property(tries = 100)
    void parseTtlAcceptsPositiveIsoDurations(@ForAll("validTtlStrings") String value) {
        Duration parsed = JwtIssuer.parseTtl("JWT_SELLER_TTL", value);
        assertThat(parsed).isEqualTo(Duration.parse(value)).isPositive();
    }

    @Property(tries = 150)
    void parseTtlRejectsOthersNamingVariableWithoutValue(@ForAll("invalidTtlStrings") String value,
            @ForAll("roles") JwtIssuer.Role role) {
        String name = role == JwtIssuer.Role.ADMIN ? "JWT_ADMIN_TTL" : "JWT_SELLER_TTL";
        assertThatThrownBy(() -> JwtIssuer.parseTtl(name, value))
                .isInstanceOf(IllegalStateException.class)
                .satisfies(e -> {
                    assertThat(e.getMessage()).contains(name);
                    if (!value.isBlank()) {
                        assertThat(e.getMessage()).doesNotContain(value);
                    }
                });
    }

    @Property(tries = 20)
    void constructorFailureNamesTheBadVariable(@ForAll("invalidTtlStrings") String bad) {
        assertThatThrownBy(() -> new JwtIssuer(SECRET, bad, "PT1H", Clock.systemUTC()))
                .hasMessageContaining("JWT_SELLER_TTL");
        assertThatThrownBy(() -> new JwtIssuer(SECRET, "PT1H", bad, Clock.systemUTC()))
                .hasMessageContaining("JWT_ADMIN_TTL");
    }
}
