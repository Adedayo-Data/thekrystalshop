package com.kiosq.common;

import java.util.regex.Pattern;

/** Nigerian phone normalisation shared by orders, auth and token recovery. */
public final class PhoneNormalizer {

    private static final Pattern NIGERIAN_PHONE = Pattern.compile("^(\\+234|234|0)[789][01]\\d{8}$");

    private PhoneNormalizer() {
    }

    /** Removes spaces and dashes, then checks the Nigerian pattern. Returns null when invalid. */
    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String cleaned = raw.replaceAll("[\\s-]", "");
        return NIGERIAN_PHONE.matcher(cleaned).matches() ? cleaned : null;
    }
}
