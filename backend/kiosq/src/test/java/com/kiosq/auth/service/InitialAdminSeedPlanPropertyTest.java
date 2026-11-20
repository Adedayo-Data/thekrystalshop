package com.kiosq.auth.service;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Feature: 02-mvp-auth-catalog, Property 7: Initial admin seed decision.
 *
 * <p>The oracle is written by hand from the requirement text: it counts characters and bytes
 * itself (the generators only use 1, 2 and 3 byte BMP characters) and checks the address shape
 * with index arithmetic instead of the production regular expression.
 *
 * <p>**Validates: Requirements 3.4, 3.5, 3.6, 3.7**
 */
class InitialAdminSeedPlanPropertyTest {

    private static final String EMAIL_VAR = "INITIAL_ADMIN_EMAIL";
    private static final String PASSWORD_VAR = "INITIAL_ADMIN_PASSWORD";

    // ---- generators ----------------------------------------------------------------------

    private static Arbitrary<String> whitespace() {
        return Arbitraries.of(" ", "\t", "\n", "  ").list().ofMaxSize(4)
                .map(l -> String.join("", l));
    }

    private static Arbitrary<String> blank() {
        return Arbitraries.oneOf(
                Arbitraries.just((String) null),
                Arbitraries.just(""),
                whitespace());
    }

    private static Arbitrary<String> word(int min, int max) {
        return Arbitraries.strings().withCharRange('a', 'z').withCharRange('A', 'Z')
                .withCharRange('0', '9').ofMinLength(min).ofMaxLength(max);
    }

    private static Arbitrary<String> validEmail() {
        return Combinators.combine(whitespace(), word(1, 20), word(1, 20), word(1, 10), whitespace())
                .as((lead, local, host, tld, trail) -> lead + local + "@" + host + "." + tld + trail);
    }

    private static Arbitrary<String> longEmail() {
        return Combinators.combine(Arbitraries.integers().between(245, 300), word(1, 5))
                .as((total, tld) -> {
                    String suffix = "@example." + tld;
                    return "a".repeat(Math.max(1, total - suffix.length())) + suffix;
                });
    }

    private static Arbitrary<String> badShapeEmail() {
        return Arbitraries.oneOf(
                word(1, 20),                                              // no @
                word(1, 10).map(w -> "@" + w + ".com"),                   // empty local
                word(1, 10).map(w -> w + "@"),                            // empty domain
                word(1, 10).map(w -> w + "@" + w),                        // no dot in domain
                word(1, 10).map(w -> w + "@" + w + "."),                  // dot last
                word(1, 10).map(w -> w + "@." + w),                       // dot first
                word(1, 10).map(w -> w + "@" + w + "@" + w + ".com"),     // two @
                word(1, 10).map(w -> w + " " + w + "@" + w + ".com"),     // inner space
                word(1, 10).map(w -> w + "@" + w + "\t.com"));            // inner tab
    }

    private static Arbitrary<String> anyNonBlankEmail() {
        return Arbitraries.frequencyOf(
                Tuple(5, validEmail()),
                Tuple(2, badShapeEmail()),
                Tuple(1, longEmail()));
    }

    private static <T> net.jqwik.api.Tuple.Tuple2<Integer, Arbitrary<? extends T>> Tuple(int w, Arbitrary<? extends T> a) {
        return net.jqwik.api.Tuple.of(w, a);
    }

    /** Characters of 1, 2 and 3 UTF-8 bytes. */
    private static Arbitrary<Character> passwordChar() {
        return Arbitraries.frequencyOf(
                Tuple(6, Arbitraries.chars().range('!', '~')),
                Tuple(2, Arbitraries.of('\u00e9', '\u00fc', '\u00f1')),
                Tuple(2, Arbitraries.of('\u20ac', '\u4e2d', '\u0e01')));
    }

    private static Arbitrary<String> nonBlankPassword() {
        return Arbitraries.frequencyOf(
                        Tuple(2, passwordChar().list().ofMinSize(1).ofMaxSize(7)),   // short
                        Tuple(4, passwordChar().list().ofMinSize(8).ofMaxSize(30)),  // mostly valid
                        Tuple(3, passwordChar().list().ofMinSize(24).ofMaxSize(80))) // near/over 72 bytes
                .map(chars -> {
                    StringBuilder sb = new StringBuilder();
                    chars.forEach(sb::append);
                    return sb.toString();
                })
                .filter(s -> !s.isBlank());
    }

    @Provide
    Arbitrary<String> emails() {
        return Arbitraries.frequencyOf(Tuple(1, blank()), Tuple(4, anyNonBlankEmail()));
    }

    @Provide
    Arbitrary<String> passwords() {
        return Arbitraries.frequencyOf(Tuple(1, blank()), Tuple(4, nonBlankPassword()));
    }

    // ---- oracle --------------------------------------------------------------------------

    private static boolean isBlank(String s) {
        if (s == null) {
            return true;
        }
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isWhitespace(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean emailOk(String raw) {
        String s = raw.trim();
        if (s.isEmpty() || s.length() > 254) {
            return false;
        }
        int at = s.indexOf('@');
        if (at < 1 || at != s.lastIndexOf('@')) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) {
                return false;
            }
        }
        String domain = s.substring(at + 1);
        for (int i = 1; i < domain.length() - 1; i++) {
            if (domain.charAt(i) == '.') {
                return true;
            }
        }
        return false;
    }

    private static boolean passwordOk(String raw) {
        int bytes = 0;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            bytes += c < 0x80 ? 1 : c < 0x800 ? 2 : 3;
        }
        return raw.length() >= 8 && bytes <= 72;
    }

    private static InitialAdminSeedPlan.Decision expected(String email, String password) {
        boolean eb = isBlank(email);
        boolean pb = isBlank(password);
        if (eb && pb) {
            return new InitialAdminSeedPlan.Decision(InitialAdminSeedPlan.Action.SKIP_UNSET, List.of());
        }
        if (eb) {
            return new InitialAdminSeedPlan.Decision(InitialAdminSeedPlan.Action.WARN_PARTIAL, List.of(EMAIL_VAR));
        }
        if (pb) {
            return new InitialAdminSeedPlan.Decision(InitialAdminSeedPlan.Action.WARN_PARTIAL, List.of(PASSWORD_VAR));
        }
        List<String> bad = new ArrayList<>();
        if (!emailOk(email)) {
            bad.add(EMAIL_VAR);
        }
        if (!passwordOk(password)) {
            bad.add(PASSWORD_VAR);
        }
        return bad.isEmpty()
                ? new InitialAdminSeedPlan.Decision(InitialAdminSeedPlan.Action.SEED, List.of())
                : new InitialAdminSeedPlan.Decision(InitialAdminSeedPlan.Action.WARN_INVALID, bad);
    }

    // ---- properties ----------------------------------------------------------------------

    // Feature: 02-mvp-auth-catalog, Property 7: Initial admin seed decision
    @Property(tries = 500)
    void decisionMatchesIndependentOracle(@ForAll("emails") String email,
                                          @ForAll("passwords") String password) {
        InitialAdminSeedPlan.Decision actual = InitialAdminSeedPlan.decide(email, password);

        assertThat(actual).isEqualTo(expected(email, password));
    }

    // Feature: 02-mvp-auth-catalog, Property 7: Initial admin seed decision
    @Property(tries = 500)
    void decisionNeverContainsThePassword(@ForAll("emails") String email,
                                          @ForAll("passwords") String password) {
        InitialAdminSeedPlan.Decision actual = InitialAdminSeedPlan.decide(email, password);

        // The Decision can only carry the two variable names and an enum action, so the
        // password value cannot leak into it.
        assertThat(actual.variableNames()).isSubsetOf(EMAIL_VAR, PASSWORD_VAR);
        assertThat(actual.action()).isIn((Object[]) InitialAdminSeedPlan.Action.values());
    }

    // Feature: 02-mvp-auth-catalog, Property 7: Initial admin seed decision
    @Property(tries = 100)
    void validPairAlwaysSeeds(@ForAll("validEmails") String email,
                              @ForAll("validPasswords") String password) {
        InitialAdminSeedPlan.Decision actual = InitialAdminSeedPlan.decide(email, password);

        assertThat(actual.action()).isEqualTo(InitialAdminSeedPlan.Action.SEED);
        assertThat(actual.variableNames()).isEmpty();
    }

    @Provide
    Arbitrary<String> validEmails() {
        return validEmail();
    }

    @Provide
    Arbitrary<String> validPasswords() {
        return Arbitraries.strings().withCharRange('!', '~').ofMinLength(8).ofMaxLength(72);
    }
}
