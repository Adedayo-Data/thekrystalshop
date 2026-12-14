package com.kiosq.auth.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kiosq.auth.repository.AdminRepository;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.common.ratelimit.LoginThrottle;
import com.kiosq.seller.entity.Seller;
import com.kiosq.seller.repository.SellerRepository;
import com.kiosq.seller.service.SellerAccountService;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Feature: 02-mvp-auth-catalog, Property 3: Account field validation accepts exactly the valid values
 * and names the first invalid field.
 *
 * <p>Drives {@link AuthService#register} with mocked collaborators (no Spring, no database). The oracle is
 * built from how each value is generated: the generators know the code point and byte counts of what they
 * produce, so nothing here calls the production validators.
 *
 * <p>**Validates: Requirements 1.2, 1.5, 5.2, 5.12, 1.12, 14.14**
 */
class AccountFieldValidationPropertyTest {

    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
    private static final List<String> ORDER = List.of("fullName", "storeName", "email", "whatsappPhone", "password");

    /** A generated JSON field. node == null means the field is missing. */
    record Field(JsonNode node, boolean valid, String expected) {
        static Field ok(String sent, String expected) {
            return new Field(JSON.textNode(sent), true, expected);
        }

        static Field bad(JsonNode node) {
            return new Field(node, false, null);
        }

        static Field badText(String s) {
            return bad(JSON.textNode(s));
        }
    }

    record Case(Field fullName, Field storeName, Field email, Field phone, Field password) {
        List<Field> fields() {
            return List.of(fullName, storeName, email, phone, password);
        }
    }

    // ---- the property ------------------------------------------------------------------------

    // Feature: 02-mvp-auth-catalog, Property 3: Account field validation accepts exactly the valid values and names the first invalid field
    @Property(tries = 500)
    void registerAcceptsExactlyValidBodiesAndNamesFirstInvalidField(@ForAll("cases") Case c) {
        Fixture f = new Fixture();
        ObjectNode body = JSON.objectNode();
        put(body, "fullName", c.fullName());
        put(body, "storeName", c.storeName());
        put(body, "email", c.email());
        put(body, "whatsappPhone", c.phone());
        put(body, "password", c.password());
        body.put("role", "ADMIN");
        body.put("id", UUID.randomUUID().toString());

        int firstInvalid = -1;
        for (int i = 0; i < 5; i++) {
            if (!c.fields().get(i).valid()) {
                firstInvalid = i;
                break;
            }
        }

        if (firstInvalid < 0) {
            f.service.register(body);
            verify(f.accounts).create(
                    c.fullName().expected(), c.storeName().expected(), c.email().expected(),
                    c.phone().expected(), "HASH:" + c.password().expected());
            // the password handed to the encoder is exactly what was sent, spaces included
            verify(f.encoder).encode(c.password().node().textValue());
        } else {
            String field = ORDER.get(firstInvalid);
            assertThatThrownBy(() -> f.service.register(body))
                    .isInstanceOfSatisfying(ApiException.class, e -> {
                        assertThat(e.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                        assertThat(e.getMessage()).startsWith(field);
                    });
            verifyNoInteractions(f.accounts, f.sellers, f.admins);
            verify(f.encoder, never()).encode(anyString());
        }
    }

    // Boundary examples from the design text (multi-byte passwords).
    @Test
    void passwordBoundaries() {
        assertThat(accepts("é".repeat(36))).isTrue();   // 72 bytes
        assertThat(accepts("é".repeat(37))).isFalse();  // 74 bytes
        assertThat(accepts("😀".repeat(7))).isFalse();  // 7 characters, 28 bytes: too short
        assertThat(accepts("😀".repeat(8))).isTrue();   // 8 characters, 32 bytes
        assertThat(accepts("  abcdef  ")).isTrue();
    }

    private static boolean accepts(String password) {
        Fixture f = new Fixture();
        ObjectNode body = JSON.objectNode();
        body.put("fullName", "Ada Obi");
        body.put("storeName", "Ada Fabrics");
        body.put("email", "ada@example.com");
        body.put("whatsappPhone", "08012345678");
        body.put("password", password);
        try {
            f.service.register(body);
            return true;
        } catch (ApiException e) {
            assertThat(e.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
            assertThat(e.getMessage()).startsWith("password");
            return false;
        }
    }

    private static void put(ObjectNode body, String name, Field f) {
        if (f.node() != null) {
            body.set(name, f.node());
        }
    }

    // ---- fixture -----------------------------------------------------------------------------

    static final class Fixture {
        final SellerAccountService accounts = mock(SellerAccountService.class);
        final SellerRepository sellers = mock(SellerRepository.class);
        final AdminRepository admins = mock(AdminRepository.class);
        final PasswordEncoder encoder = mock(PasswordEncoder.class);
        final JwtIssuer jwt = mock(JwtIssuer.class);
        final AuthService service;

        Fixture() {
            when(encoder.encode(anyString())).thenAnswer(i -> "HASH:" + i.getArgument(0));
            when(sellers.findByEmailLower(anyString())).thenReturn(Optional.empty());
            when(sellers.findByWhatsappPhone(anyString())).thenReturn(Optional.empty());
            when(jwt.issueWithExpiry(any(), any()))
                    .thenReturn(new JwtIssuer.Issued("jwt", java.time.Instant.parse("2026-01-01T00:15:00Z")));
            when(accounts.create(anyString(), anyString(), anyString(), anyString(), anyString()))
                    .thenAnswer(i -> new Seller(UUID.randomUUID(), i.getArgument(2), i.getArgument(4),
                            i.getArgument(0), i.getArgument(1), i.getArgument(3)));
            LoginThrottle throttle = new LoginThrottle(10, Duration.ofMinutes(15), 100,
                    Duration.ofHours(1), System::nanoTime);
            service = new AuthService(accounts, sellers, admins, encoder, jwt, throttle);
            clearInvocations(encoder, accounts, sellers, admins);
        }
    }

    // ---- generators --------------------------------------------------------------------------

    @Provide
    Arbitrary<Case> cases() {
        return Combinators.combine(nameField(), nameField(), emailField(), phoneField(), passwordField())
                .as(Case::new);
    }

    private static Arbitrary<Field> weighted(Arbitrary<Field> valid, Arbitrary<Field> invalid) {
        return Arbitraries.frequencyOf(
                net.jqwik.api.Tuple.of(6, valid), net.jqwik.api.Tuple.of(2, invalid));
    }

    private static Arbitrary<JsonNode> notText() {
        return Arbitraries.of(
                JSON.numberNode(42), JSON.numberNode(1.5), JSON.booleanNode(true), JSON.nullNode(),
                JSON.arrayNode().add("x"), JSON.objectNode().put("a", "b"));
    }

    private static Arbitrary<String> pad() {
        return Arbitraries.of(" ", "\t").list().ofMaxSize(3).map(l -> String.join("", l));
    }

    private static Arbitrary<String> joined(Arbitrary<String> piece, int min, int max) {
        return piece.list().ofMinSize(min).ofMaxSize(max).map(l -> String.join("", l));
    }

    // fullName / storeName: text of 1..100 code points after stripping
    private static Arbitrary<Field> nameField() {
        Arbitrary<String> piece = Arbitraries.of("a", "B", " ", "é", "漢", "😀", "-", "9");
        // x + core + y has 2..100 code points; a lone "x" gives 1.
        Arbitrary<String> inner = Arbitraries.oneOf(
                Arbitraries.just("x"),
                joined(piece, 0, 98).map(core -> "x" + core + "y"));
        Arbitrary<Field> valid = Combinators.combine(pad(), inner, pad())
                .as((l, s, r) -> Field.ok(l + s + r, s));
        Arbitrary<Field> tooLong = Combinators.combine(pad(), joined(piece, 99, 150), pad())
                .as((l, core, r) -> Field.badText(l + "x" + core + "y" + r));
        Arbitrary<Field> blank = pad().map(Field::badText);
        Arbitrary<Field> notTextOrMissing = Arbitraries.oneOf(
                notText().map(Field::bad), Arbitraries.just(Field.bad(null)));
        return weighted(valid, Arbitraries.oneOf(tooLong, blank, notTextOrMissing));
    }

    // email: local@domain.tld, any letter case, surrounding spaces or tabs trimmed, 254 characters at most
    private static Arbitrary<Field> emailField() {
        Arbitrary<String> local = Arbitraries.strings()
                .withChars("abcXYZ0129._+-").ofMinLength(1).ofMaxLength(20);
        Arbitrary<String> label = Arbitraries.strings().withChars("abQR019-").ofMinLength(1).ofMaxLength(10);
        Arbitrary<String> tld = Arbitraries.strings().withChars("comNGnet").ofMinLength(2).ofMaxLength(5);
        Arbitrary<Field> valid = Combinators.combine(pad(), local, label, tld, pad())
                .as((l, lo, la, t, r) -> {
                    String address = lo + "@" + la + "." + t;
                    return Field.ok(l + address + r, address.toLowerCase(java.util.Locale.ROOT));
                });
        Arbitrary<Field> badShape = Arbitraries.of("", " ", "plain", "a@b", "@b.co", "a@@b.co", "a b@c.de",
                "a@b c.de", "a@b.").map(Field::badText);
        Arbitrary<Field> tooLong = Arbitraries.integers().between(250, 300)
                .map(n -> Field.badText("a".repeat(n) + "@b.co"));
        Arbitrary<Field> notTextOrMissing = Arbitraries.oneOf(
                notText().map(Field::bad), Arbitraries.just(Field.bad(null)));
        return weighted(valid, Arbitraries.oneOf(badShape, tooLong, notTextOrMissing));
    }

    // whatsappPhone: (+234|234|0), [789], [01], eight digits; spaces and dashes allowed anywhere
    private static Arbitrary<Field> phoneField() {
        Arbitrary<String> prefix = Arbitraries.of("+234", "234", "0");
        Arbitrary<String> d1 = Arbitraries.of("7", "8", "9");
        Arbitrary<String> d2 = Arbitraries.of("0", "1");
        Arbitrary<String> eight = Arbitraries.strings().numeric().ofLength(8);
        Arbitrary<List<Boolean>> seps = Arbitraries.of(true, false, false, false, false).list().ofSize(14);
        Arbitrary<Field> valid = Combinators.combine(prefix, d1, d2, eight, seps).as((p, a, b, e, s) -> {
            String core = p + a + b + e;
            StringBuilder sent = new StringBuilder();
            for (int i = 0; i < core.length(); i++) {
                sent.append(core.charAt(i));
                if (s.get(i)) {
                    sent.append(i % 2 == 0 ? " " : "-");
                }
            }
            return Field.ok(sent.toString(), core);
        });
        Arbitrary<Field> badDigit1 = Combinators.combine(prefix, Arbitraries.of("0", "1", "2", "3", "4", "5", "6"),
                d2, eight).as((p, a, b, e) -> Field.badText(p + a + b + e));
        Arbitrary<Field> badDigit2 = Combinators.combine(prefix, d1, Arbitraries.of("2", "3", "4", "5", "6", "7", "8", "9"),
                eight).as((p, a, b, e) -> Field.badText(p + a + b + e));
        Arbitrary<Field> badLength = Combinators.combine(prefix, d1, d2,
                        Arbitraries.of(7, 9, 10).flatMap(n -> Arbitraries.strings().numeric().ofLength(n)))
                .as((p, a, b, e) -> Field.badText(p + a + b + e));
        Arbitrary<Field> junk = Arbitraries.of("", " ", "abc", "08012345678a", "++2348012345678", "+1 555 555 5555",
                "0801-234-567x").map(Field::badText);
        Arbitrary<Field> notTextOrMissing = Arbitraries.oneOf(
                notText().map(Field::bad), Arbitraries.just(Field.bad(null)));
        return weighted(valid, Arbitraries.oneOf(badDigit1, badDigit2, badLength, junk, notTextOrMissing));
    }

    // password: at least 8 characters (code points) and at most 72 UTF-8 bytes, never trimmed
    private static Arbitrary<Field> passwordField() {
        record Piece(String text, int bytes) {
        }
        Arbitrary<Piece> piece = Arbitraries.frequencyOf(
                net.jqwik.api.Tuple.of(5, Arbitraries.just(new Piece("a", 1))),
                net.jqwik.api.Tuple.of(1, Arbitraries.just(new Piece(" ", 1))),
                net.jqwik.api.Tuple.of(2, Arbitraries.just(new Piece("é", 2))),
                net.jqwik.api.Tuple.of(1, Arbitraries.just(new Piece("漢", 3))),
                net.jqwik.api.Tuple.of(1, Arbitraries.just(new Piece("😀", 4))));
        Arbitrary<Field> text = piece.list().ofMaxSize(60).map(l -> {
            String s = l.stream().map(Piece::text).reduce("", String::concat);
            int chars = l.size();
            int bytes = l.stream().mapToInt(Piece::bytes).sum();
            boolean ok = chars >= 8 && bytes <= 72;
            return ok ? Field.ok(s, s) : Field.badText(s);
        });
        Arbitrary<Field> notTextOrMissing = Arbitraries.oneOf(
                notText().map(Field::bad), Arbitraries.just(Field.bad(null)));
        return Arbitraries.frequencyOf(
                net.jqwik.api.Tuple.of(8, text), net.jqwik.api.Tuple.of(1, notTextOrMissing));
    }
}
