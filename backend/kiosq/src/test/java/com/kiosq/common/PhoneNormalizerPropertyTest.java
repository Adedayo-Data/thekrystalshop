package com.kiosq.common;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Property 1 of 02-mvp-auth-catalog. Pure, no Spring and no database. */
class PhoneNormalizerPropertyTest {

    /** Independent oracle for the legacy OrderService rule, written by hand without regex. */
    private static String legacy(String raw) {
        if (raw == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            boolean ws = c == ' ' || c == '\t' || c == '\n' || c == '\u000B' || c == '\f' || c == '\r';
            if (!ws && c != '-') {
                sb.append(c);
            }
        }
        String s = sb.toString();
        int start;
        if (s.startsWith("+234")) {
            start = 4;
        } else if (s.startsWith("234")) {
            start = 3;
        } else if (s.startsWith("0")) {
            start = 1;
        } else {
            return null;
        }
        if (s.length() != start + 10) {
            return null;
        }
        char a = s.charAt(start);
        char b = s.charAt(start + 1);
        if (a != '7' && a != '8' && a != '9') {
            return null;
        }
        if (b != '0' && b != '1') {
            return null;
        }
        for (int i = start + 2; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return null;
            }
        }
        return s;
    }

    @Provide
    Arbitrary<String> validCore() {
        Arbitrary<String> head = Arbitraries.of("7", "8", "9")
                .flatMap(a -> Arbitraries.of("0", "1").map(b -> a + b));
        Arbitrary<String> tail = Arbitraries.strings().withCharRange('0', '9').ofLength(8);
        return Arbitraries.of("+234", "234", "0")
                .flatMap(p -> head.flatMap(h -> tail.map(t -> p + h + t)));
    }

    @Provide
    Arbitrary<String> phones() {
        Arbitrary<String> noise = Arbitraries.of(" ", "-", "\n", "\t", "\r", "\u000B", "\f", "a", "x", "+",
                "\u0663", "\uFF11", "\u00A0", "\u2003");
        Arbitrary<String> mutated = validCore().flatMap(core ->
                noise.list().ofMaxSize(4).flatMap(list ->
                        Arbitraries.integers().between(0, core.length()).map(pos -> {
                            StringBuilder sb = new StringBuilder(core);
                            int at = pos;
                            for (String n : list) {
                                sb.insert(Math.min(at, sb.length()), n);
                                at++;
                            }
                            return sb.toString();
                        })));
        Arbitrary<String> messy = Arbitraries.strings()
                .withChars("0123456789+- \n\tabc\u0663\uFF11").ofMaxLength(20);
        Arbitrary<String> overLong = validCore().map(c -> c + "0123456789");
        Arbitrary<String> trailingNewline = validCore().map(c -> c + "\n");
        Arbitrary<String> leadingNewline = validCore().map(c -> "\n" + c);
        Arbitrary<String> unicodeDigits = validCore().map(c -> c.substring(0, c.length() - 1) + "\u0663");
        return Arbitraries.oneOf(validCore(), mutated, messy, overLong, trailingNewline, leadingNewline,
                unicodeDigits, Arbitraries.strings().ofMaxLength(15));
    }

    // Feature: 02-mvp-auth-catalog, Property 1: Phone normalisation matches the legacy rule and is idempotent
    // **Validates: Requirements 1.4, 2.1, 5.2, 17.2, 13.7**
    @Property(tries = 500)
    void matchesLegacyRuleAndIsIdempotent(@ForAll("phones") String s) {
        String result = PhoneNormalizer.normalize(s);
        assertThat(result).isEqualTo(legacy(s));
        if (result != null) {
            assertThat(PhoneNormalizer.normalize(result)).isEqualTo(result);
        }
    }

    @Property(tries = 100)
    void nullIsRejected() {
        assertThat(PhoneNormalizer.normalize(null)).isNull();
    }
}
