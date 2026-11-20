package com.kiosq.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kiosq.auth.entity.Admin;
import com.kiosq.auth.repository.AdminRepository;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.common.ratelimit.LoginThrottle;
import com.kiosq.seller.entity.Seller;
import com.kiosq.seller.repository.SellerRepository;
import com.kiosq.seller.service.SellerAccountService;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Feature: 02-mvp-auth-catalog, Property 5: Login failures are indistinguishable and always do one BCrypt
 * comparison.
 *
 * <p>Drives {@link AuthService} with a spy encoder and mocked repositories. No Spring, no database.
 *
 * <p><b>Validates: Requirements 2.3, 2.4, 2.5, 2.12, 2.13</b>
 */
class AuthServiceLoginFailurePropertyTest {

    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    /** Counts matches calls. encode and matches are cheap and deterministic. */
    static final class SpyEncoder implements PasswordEncoder {
        final AtomicInteger matchCalls = new AtomicInteger();

        @Override
        public String encode(CharSequence raw) {
            return "hash:" + raw;
        }

        @Override
        public boolean matches(CharSequence raw, String encoded) {
            matchCalls.incrementAndGet();
            return encoded.equals("hash:" + raw);
        }
    }

    private enum Kind { UNKNOWN_ACCOUNT, WRONG_PASSWORD, OVER_72_BYTES }

    private record Fixture(AuthService service, SpyEncoder encoder, SellerRepository sellers,
                           AdminRepository admins) {
    }

    private static Fixture fixture() {
        SpyEncoder encoder = new SpyEncoder();
        SellerRepository sellers = mock(SellerRepository.class);
        AdminRepository admins = mock(AdminRepository.class);
        // Far above anything one try can use, so the throttle is never exhausted.
        LoginThrottle throttle = new LoginThrottle(1_000_000, Duration.ofMinutes(15), 1_000,
                Duration.ofMinutes(15), System::nanoTime);
        AuthService service = new AuthService(mock(SellerAccountService.class), sellers, admins, encoder,
                mock(JwtIssuer.class), throttle);
        return new Fixture(service, encoder, sellers, admins);
    }

    private static ObjectNode body(String loginField, String login, String password) {
        ObjectNode n = JSON.objectNode();
        n.put(loginField, login);
        n.put("password", password);
        return n;
    }

    // ---- generators ----

    @Provide
    Arbitrary<String> identifiers() {
        Arbitrary<String> email = Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(12)
                .map(s -> s + "@example.com");
        Arbitrary<String> phone = Arbitraries.strings().numeric().ofMinLength(8).ofMaxLength(14)
                .map(s -> "0" + s);
        Arbitrary<String> garbage = Arbitraries.strings().ofMinLength(1).ofMaxLength(40)
                .filter(s -> !s.isBlank());
        return Arbitraries.oneOf(email, phone, garbage);
    }

    @Provide
    Arbitrary<String> shortPasswords() {
        return Arbitraries.strings().alpha().numeric().ofMinLength(1).ofMaxLength(60);
    }

    @Provide
    Arbitrary<String> longPasswords() {
        // 73 to 200 ASCII bytes, so over the 72-byte BCrypt limit and still within the 254 character cap.
        return Arbitraries.strings().alpha().numeric().ofMinLength(73).ofMaxLength(200);
    }

    // ---- failures are indistinguishable and use exactly one comparison ----

    @Property(tries = 300)
    void sellerLoginFailuresAreIdenticalAndCompareOnce(
            @ForAll("identifiers") String identifier,
            @ForAll("shortPasswords") String shortPassword,
            @ForAll("longPasswords") String longPassword,
            @ForAll Kind kind) {
        Fixture f = fixture();
        String password = kind == Kind.OVER_72_BYTES ? longPassword : shortPassword;
        if (kind != Kind.UNKNOWN_ACCOUNT) {
            String stored = kind == Kind.WRONG_PASSWORD ? "hash:" + password + "x" : "hash:" + password;
            Seller seller = new Seller(UUID.randomUUID(), "a@example.com", stored, "Name");
            when(f.sellers.findByEmailLower(any())).thenReturn(Optional.of(seller));
            when(f.sellers.findByWhatsappPhone(any())).thenReturn(Optional.of(seller));
        }
        int before = f.encoder.matchCalls.get();

        assertThatThrownBy(() -> f.service.loginSeller(body("identifier", identifier, password)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(ErrorCode.UNAUTHORIZED);
                    assertThat(e.getMessage()).isEqualTo(AuthService.LOGIN_FAILED);
                    assertThat(e.httpStatus()).isEqualTo(401);
                });
        assertThat(f.encoder.matchCalls.get() - before).isEqualTo(1);
    }

    @Property(tries = 200)
    void adminLoginFailuresAreIdenticalAndCompareOnce(
            @ForAll("identifiers") String email,
            @ForAll("shortPasswords") String shortPassword,
            @ForAll("longPasswords") String longPassword,
            @ForAll Kind kind) {
        Fixture f = fixture();
        String password = kind == Kind.OVER_72_BYTES ? longPassword : shortPassword;
        if (kind != Kind.UNKNOWN_ACCOUNT) {
            String stored = kind == Kind.WRONG_PASSWORD ? "hash:" + password + "x" : "hash:" + password;
            when(f.admins.findByEmailLower(any()))
                    .thenReturn(Optional.of(new Admin(UUID.randomUUID(), "a@example.com", stored)));
        }
        int before = f.encoder.matchCalls.get();

        assertThatThrownBy(() -> f.service.loginAdmin(body("email", email, password)))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(ErrorCode.UNAUTHORIZED);
                    assertThat(e.getMessage()).isEqualTo(AuthService.LOGIN_FAILED);
                });
        assertThat(f.encoder.matchCalls.get() - before).isEqualTo(1);
    }

    // ---- invalid credentials: validation error, no comparison, no lookup ----

    private enum Bad { MISSING, JSON_NULL, NUMBER, BLANK, TOO_LONG }

    private static void put(ObjectNode n, String field, Bad bad, boolean isPassword) {
        switch (bad) {
            case MISSING -> { }
            case JSON_NULL -> n.putNull(field);
            case NUMBER -> n.put(field, 12345);
            case BLANK -> n.put(field, "  \t ");
            case TOO_LONG -> n.put(field, "a".repeat(255));
        }
    }

    @Property(tries = 300)
    void invalidCredentialsAreRejectedBeforeAnyLookupOrComparison(
            @ForAll("identifiers") String validIdentifier,
            @ForAll("shortPasswords") String validPassword,
            @ForAll Bad bad,
            @ForAll boolean badIsPassword,
            @ForAll boolean admin) {
        Fixture f = fixture();
        String loginField = admin ? "email" : "identifier";
        ObjectNode n = JSON.objectNode();
        if (badIsPassword) {
            n.put(loginField, validIdentifier);
            put(n, "password", bad, true);
        } else {
            put(n, loginField, bad, false);
            n.put("password", validPassword);
        }

        assertThatThrownBy(() -> {
            if (admin) {
                f.service.loginAdmin(n);
            } else {
                f.service.loginSeller(n);
            }
        })
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
        assertThat(f.encoder.matchCalls.get()).isZero();
        verifyNoInteractions(f.sellers, f.admins);
    }

    @Property(tries = 20)
    void nonObjectBodiesAreRejectedBeforeAnyLookupOrComparison(@ForAll boolean admin, @ForAll boolean nullBody) {
        Fixture f = fixture();
        JsonNode body = nullBody ? null : JSON.arrayNode();

        assertThatThrownBy(() -> {
            if (admin) {
                f.service.loginAdmin(body);
            } else {
                f.service.loginSeller(body);
            }
        })
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR));
        assertThat(f.encoder.matchCalls.get()).isZero();
        verifyNoInteractions(f.sellers, f.admins);
    }
}
