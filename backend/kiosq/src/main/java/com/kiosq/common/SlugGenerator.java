package com.kiosq.common;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;

/** Turns a store name into a kebab-case slug for public links, for example "HydraGlow Essentials" to "hydraglow-essentials". */
public final class SlugGenerator {

    public static final int MAX_LENGTH = 60;

    /** Words that would clash with app routes or look official. A store cannot use these as its slug. */
    private static final Set<String> RESERVED = Set.of(
            "admin", "app", "api", "login", "signup", "s", "p", "o",
            "orders", "terms", "privacy", "auth", "stores", "support", "kiosq");

    private SlugGenerator() {
    }

    /** Lowercase letters, digits and single hyphens. Returns an empty string when nothing usable is left. */
    public static String slugify(String storeName) {
        if (storeName == null) {
            return "";
        }
        String folded = Normalizer.normalize(storeName, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        String slug = folded.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (slug.length() > MAX_LENGTH) {
            slug = slug.substring(0, MAX_LENGTH).replaceAll("-+$", "");
        }
        return slug;
    }

    public static boolean isReserved(String slug) {
        return RESERVED.contains(slug);
    }
}
