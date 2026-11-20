package com.kiosq.auth.service;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Pure decision for the initial admin seed. Looks only at the two environment values and
 * returns variable names, never the values themselves.
 */
public final class InitialAdminSeedPlan {

    public static final String EMAIL_VARIABLE = "INITIAL_ADMIN_EMAIL";
    public static final String PASSWORD_VARIABLE = "INITIAL_ADMIN_PASSWORD";

    private static final Pattern EMAIL_SHAPE = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final int MAX_EMAIL_LENGTH = 254;
    private static final int MIN_PASSWORD_CHARS = 8;
    private static final int MAX_PASSWORD_BYTES = 72;

    public enum Action { SEED, SKIP_UNSET, WARN_PARTIAL, WARN_INVALID }

    /** {@code variableNames} is empty for SEED and SKIP_UNSET. */
    public record Decision(Action action, List<String> variableNames) {
        public Decision {
            variableNames = List.copyOf(variableNames);
        }
    }

    private InitialAdminSeedPlan() {
    }

    public static Decision decide(String rawEmail, String rawPassword) {
        boolean emailBlank = rawEmail == null || rawEmail.isBlank();
        boolean passwordBlank = rawPassword == null || rawPassword.isBlank();

        if (emailBlank && passwordBlank) {
            return new Decision(Action.SKIP_UNSET, List.of());
        }
        if (emailBlank) {
            return new Decision(Action.WARN_PARTIAL, List.of(EMAIL_VARIABLE));
        }
        if (passwordBlank) {
            return new Decision(Action.WARN_PARTIAL, List.of(PASSWORD_VARIABLE));
        }

        List<String> invalid = new java.util.ArrayList<>(2);
        if (!isValidEmail(rawEmail)) {
            invalid.add(EMAIL_VARIABLE);
        }
        if (!isValidPassword(rawPassword)) {
            invalid.add(PASSWORD_VARIABLE);
        }
        if (!invalid.isEmpty()) {
            return new Decision(Action.WARN_INVALID, invalid);
        }
        return new Decision(Action.SEED, List.of());
    }

    private static boolean isValidEmail(String raw) {
        String email = raw.strip().toLowerCase(Locale.ROOT);
        return !email.isEmpty()
                && email.length() <= MAX_EMAIL_LENGTH
                && EMAIL_SHAPE.matcher(email).matches();
    }

    private static boolean isValidPassword(String raw) {
        return raw.codePointCount(0, raw.length()) >= MIN_PASSWORD_CHARS
                && raw.getBytes(StandardCharsets.UTF_8).length <= MAX_PASSWORD_BYTES;
    }
}
