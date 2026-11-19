package com.kiosq.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kiosq.auth.entity.Admin;
import com.kiosq.auth.repository.AdminRepository;
import com.kiosq.common.SecurityConfig;
import com.kiosq.seller.entity.Seller;
import com.kiosq.seller.repository.SellerRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.context.support.TestPropertySourceUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

// Feature: order-lifecycle-escrow, Property 33: Admin identity and role resolution
/**
 * Validates: Requirements 1.12, 1.13, 9.11, 12.3, 12.9, 13.5, 13.12, 16.18.
 * Runs the real SecurityConfig, JwtAuthFilter and PrincipalResolver against in-memory repositories.
 */
class AdminIdentityRoleResolutionPropertyTest {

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

        @PostMapping("/api/v1/admin/probe")
        String adminPost(@AuthenticationPrincipal AdminPrincipal admin) {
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

    private static String token(String role, UUID sub) {
        return Jwts.builder().subject(sub.toString()).claim("role", role)
                .expiration(new Date(System.currentTimeMillis() + 600_000))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8))).compact();
    }

    private static UUID newSeller() {
        UUID id = UUID.randomUUID();
        SELLER_IDS.add(id);
        return id;
    }

    private static UUID newAdmin() {
        UUID id = UUID.randomUUID();
        ADMIN_IDS.add(id);
        return id;
    }

    @Provide
    Arbitrary<UUID> uuids() {
        return Arbitraries.create(UUID::randomUUID);
    }

    @Provide
    Arbitrary<Boolean> flags() {
        return Arbitraries.of(true, false);
    }

    @Property(tries = 60)
    void sellerTokenIsForbiddenOnEveryAdminPath(@ForAll("flags") boolean usePost) throws Exception {
        UUID seller = newSeller();
        var req = usePost ? post("/api/v1/admin/probe") : get("/api/v1/admin/probe");
        MVC.perform(req.header("Authorization", "Bearer " + token("SELLER", seller)))
                .andExpect(r -> assertThat(r.getResponse().getStatus()).isEqualTo(403));
    }

    @Property(tries = 60)
    void swappedSubjectsAreUnauthorized(@ForAll("flags") boolean sellerRoleWithAdminId) throws Exception {
        UUID seller = newSeller();
        UUID admin = newAdmin();
        String role = sellerRoleWithAdminId ? "SELLER" : "ADMIN";
        UUID sub = sellerRoleWithAdminId ? admin : seller;
        String path = sellerRoleWithAdminId ? "/api/v1/seller/probe" : "/api/v1/admin/probe";
        MVC.perform(get(path).header("Authorization", "Bearer " + token(role, sub)))
                .andExpect(r -> assertThat(r.getResponse().getStatus()).isEqualTo(401));
    }

    @Property(tries = 60)
    void unknownSubjectOrRoleIsUnauthorized(@ForAll("uuids") UUID unknown) throws Exception {
        for (String role : new String[] {"ADMIN", "SELLER", "OWNER"}) {
            String path = role.equals("SELLER") ? "/api/v1/seller/probe" : "/api/v1/admin/probe";
            MVC.perform(get(path).header("Authorization", "Bearer " + token(role, unknown)))
                    .andExpect(r -> assertThat(r.getResponse().getStatus()).isEqualTo(401));
        }
    }

    @Property(tries = 60)
    void adminIdentityEqualsExistingAdminsId(@ForAll("flags") boolean usePost) throws Exception {
        UUID admin = newAdmin();
        var req = usePost ? post("/api/v1/admin/probe") : get("/api/v1/admin/probe");
        var result = MVC.perform(req.header("Authorization", "Bearer " + token("ADMIN", admin))).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        UUID recorded = UUID.fromString(result.getResponse().getContentAsString());
        assertThat(recorded).isEqualTo(admin);
        assertThat(ADMIN_IDS).contains(recorded);
    }

    @Property(tries = 30)
    void adminTokenIsForbiddenOnSellerPaths(@ForAll("uuids") UUID ignored) throws Exception {
        UUID admin = newAdmin();
        MVC.perform(get("/api/v1/seller/probe").header("Authorization", "Bearer " + token("ADMIN", admin)))
                .andExpect(r -> assertThat(r.getResponse().getStatus()).isEqualTo(403));
    }

    @Property(tries = 20)
    void missingTokenIsUnauthorized(@ForAll("uuids") UUID ignored) throws Exception {
        MVC.perform(get("/api/v1/admin/probe"))
                .andExpect(r -> assertThat(r.getResponse().getStatus()).isEqualTo(401));
    }
}
