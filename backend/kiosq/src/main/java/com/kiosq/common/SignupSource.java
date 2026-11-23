package com.kiosq.common;

import java.util.Locale;
import java.util.regex.Pattern;

/** A short tag from a ?ref= link. Lowercase letters, digits, hyphen and underscore, 1 to 40 characters. */
public final class SignupSource {

    private static final Pattern VALID = Pattern.compile("^[a-z0-9_-]{1,40}$");

    private SignupSource() {
    }

    /** Returns the cleaned tag, or null when it is missing or not valid. A bad tag is ignored, never an error. */
    public static String clean(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        return VALID.matcher(value).matches() ? value : null;
    }
}
