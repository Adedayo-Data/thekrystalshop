package com.kiosq.common.ratelimit;

import com.kiosq.common.PhoneNormalizer;
import java.util.Locale;

/** Builds the throttle key for a login identifier. Pure, no logging. */
public final class LoginIdentifierKey {

    /** Shared key for identifiers that are neither an email nor a valid phone. */
    public static final String INVALID = "invalid-identifier";

    private LoginIdentifierKey() {
    }

    /** Email (contains '@'): trimmed and lowercased. Otherwise the normalised phone, or {@link #INVALID}. */
    public static String seller(String identifier) {
        if (identifier == null) {
            return INVALID;
        }
        if (identifier.indexOf('@') >= 0) {
            return identifier.trim().toLowerCase(Locale.ROOT);
        }
        String phone = PhoneNormalizer.normalize(identifier.trim());
        return phone != null ? phone : INVALID;
    }

    /** Admin email: trimmed and lowercased. */
    public static String admin(String email) {
        if (email == null) {
            return INVALID;
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
