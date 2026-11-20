package com.kiosq.common;

import java.util.Locale;
import java.util.regex.Pattern;

/** Email normalisation: trim, lowercase, shape and length check. */
public final class EmailNormalizer {

    private static final Pattern SHAPE = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final int MAX_LENGTH = 254;

    private EmailNormalizer() {
    }

    /** Trim, lowercase (Locale.ROOT), then check shape and length 1..254. Returns null when invalid. */
    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty() || value.length() > MAX_LENGTH) {
            return null;
        }
        return SHAPE.matcher(value).matches() ? value : null;
    }
}
