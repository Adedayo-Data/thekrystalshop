package com.kiosq.auth.service;

import java.nio.charset.StandardCharsets;

/** Password rules for registration. The password is never trimmed or changed. */
public final class PasswordRules {

    public static final int MIN_CHARS = 8;
    public static final int MAX_BYTES = 72;

    private PasswordRules() {
    }

    /** True when there are at least 8 characters (code points) and the UTF-8 encoding is at most 72 bytes (BCrypt limit). */
    public static boolean validForRegistration(String p) {
        return p != null
                && p.codePointCount(0, p.length()) >= MIN_CHARS
                && p.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES;
    }
}
