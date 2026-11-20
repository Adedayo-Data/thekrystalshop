package com.kiosq.common;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/** Property 2 of 02-mvp-auth-catalog. The oracle uses plain string scans, not the production regex. */
class EmailNormalizerPropertyTest {

    private static final String WS = " \t\n\u000B\f\r";

    // Feature: 02-mvp-auth-catalog, Property 2: Email normalisation is trim, lowercase, shape check and idempotent
    // **Validates: Requirements 1.3, 2.1**
    @Property(tries = 500)
    void normalizeMatchesIndependentOracle(@ForAll("emailLikeStrings") String s) {
        assertThat(EmailNormalizer.normalize(s)).isEqualTo(oracle(s));
    }

    // Feature: 02-mvp-auth-catalog, Property 2: Email normalisation is trim, lowercase, shape check and idempotent
    // **Validates: Requirements 1.3, 2.1**
    @Property(tries = 500)
    void normalizeIsIdempotent(@ForAll("emailLikeStrings") String s) {
        String n = EmailNormalizer.normalize(s);
        if (n != null) {
            assertThat(EmailNormalizer.normalize(n)).isEqualTo(n);
        }
    }

    // Feature: 02-mvp-auth-catalog, Property 2: Email normalisation is trim, lowercase, shape check and idempotent
    // **Validates: Requirements 1.3, 2.1**
    @Property(tries = 200)
    void validAddressesAreAcceptedAndLowercased(@ForAll("validEmails") String email,
                                                @ForAll("padding") String left,
                                                @ForAll("padding") String right) {
        String result = EmailNormalizer.normalize(left + email + right);
        assertThat(result).isEqualTo(email.toLowerCase(Locale.ROOT));
    }

    @Property(tries = 100)
    void nullIsRejected(@ForAll("padding") String ignored) {
        assertThat(EmailNormalizer.normalize(null)).isNull();
    }

    /** Spec: shape local@domain.tld, no whitespace, at most 254 characters, result is trimmed and lowercased. */
    private static String oracle(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && s.charAt(start) <= ' ') {
            start++;
        }
        while (end > start && s.charAt(end - 1) <= ' ') {
            end--;
        }
        String t = s.substring(start, end);
        if (t.isEmpty() || t.length() > 254) {
            return null;
        }
        for (int i = 0; i < t.length(); i++) {
            if (WS.indexOf(t.charAt(i)) >= 0) {
                return null;
            }
        }
        int at = t.indexOf('@');
        if (at < 1 || t.indexOf('@', at + 1) >= 0) {
            return null;
        }
        String domain = t.substring(at + 1);
        boolean hasInnerDot = false;
        for (int i = 1; i < domain.length() - 1; i++) {
            if (domain.charAt(i) == '.') {
                hasInnerDot = true;
                break;
            }
        }
        return hasInnerDot ? t.toLowerCase(Locale.ROOT) : null;
    }

    @Provide
    Arbitrary<String> padding() {
        return Arbitraries.strings().withChars(' ', '\t', '\n', '\r').ofMaxLength(3);
    }

    @Provide
    Arbitrary<String> validEmails() {
        Arbitrary<String> part = Arbitraries.strings()
                .withCharRange('a', 'z').withCharRange('A', 'Z').withCharRange('0', '9')
                .withChars('.', '-', '_', '+').ofMinLength(1).ofMaxLength(20);
        Arbitrary<String> label = Arbitraries.strings()
                .withCharRange('a', 'z').withCharRange('A', 'Z').withCharRange('0', '9')
                .ofMinLength(1).ofMaxLength(10);
        return Combinators.combine(part, label, label).as((l, d, tld) -> l + "@" + d + "." + tld);
    }

    @Provide
    Arbitrary<String> emailLikeStrings() {
        Arbitrary<String> chars = Arbitraries.strings()
                .withCharRange('a', 'z').withCharRange('A', 'Z').withCharRange('0', '9')
                .withChars('.', '@', '-', '_', ' ', '\t', '\n', '\r', '\u000B', '\f', '\u0001', 'é', 'Ü', '٣')
                .ofMaxLength(30);
        Arbitrary<String> structured = Combinators.combine(chars, chars, chars)
                .as((a, b, c) -> a + "@" + b + "." + c);
        Arbitrary<String> overLong = Arbitraries.integers().between(240, 270).map(n -> "a".repeat(n - 6) + "@b.com");
        Arbitrary<String> padded = Combinators.combine(padding(), validEmails(), padding())
                .as((l, e, r) -> l + e + r);
        return Arbitraries.oneOf(chars, structured, overLong, padded, validEmails());
    }
}
