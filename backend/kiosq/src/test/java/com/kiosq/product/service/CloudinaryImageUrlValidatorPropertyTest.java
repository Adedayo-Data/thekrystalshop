package com.kiosq.product.service;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Property 11 of 02-mvp-auth-catalog. URLs are built from parts, and every mutation class
 * must be rejected.
 * <p>
 * <b>Validates: Requirements 6.3, 14.8</b>
 */
class CloudinaryImageUrlValidatorPropertyTest {

    private static final String HOST = "res.cloudinary.com";

    /** Cloud name with at least 2 characters, starting with a lowercase letter. */
    @Provide
    Arbitrary<String> cloudNames() {
        Arbitrary<String> first = Arbitraries.chars().range('a', 'z').map(String::valueOf);
        Arbitrary<String> rest = Arbitraries.strings().withChars("abcdefghijklmnopqrstuvwxyz0123456789_-")
                .ofMinLength(1).ofMaxLength(12);
        return Combinators.combine(first, rest).as((a, b) -> a + b);
    }

    /** A single safe path segment: never empty, never "." or "..". */
    @Provide
    Arbitrary<String> segments() {
        return Arbitraries.strings().withChars("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_-.,")
                .ofMinLength(1).ofMaxLength(20)
                .filter(s -> !s.equals(".") && !s.equals(".."));
    }

    @Provide
    Arbitrary<List<String>> segmentLists() {
        return segments().list().ofMinSize(1).ofMaxSize(4);
    }

    @Provide
    Arbitrary<String> queries() {
        return Arbitraries.of("", "?a=b", "?x=1&y=2", "?");
    }

    @Provide
    Arbitrary<String> hostCases() {
        return Arbitraries.of(HOST, "RES.CLOUDINARY.COM", "Res.Cloudinary.Com");
    }

    private static String valid(String cloud, List<String> segs, String query) {
        return "https://" + HOST + "/" + cloud + "/image/upload/" + String.join("/", segs) + query;
    }

    private static String swapCase(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            sb.append(Character.isLowerCase(c) ? Character.toUpperCase(c) : c);
        }
        return sb.toString();
    }

    // Feature: 02-mvp-auth-catalog, Property 11: Cloudinary URL validation
    @Property(tries = 500)
    void generatedValidUrlsAreAccepted(@ForAll("cloudNames") String cloud,
                                       @ForAll("segmentLists") List<String> segs,
                                       @ForAll("queries") String query,
                                       @ForAll("hostCases") String host) {
        CloudinaryImageUrlValidator v = new CloudinaryImageUrlValidator(cloud);
        String url = "https://" + host + "/" + cloud + "/image/upload/" + String.join("/", segs) + query;
        assertThat(v.isValid(url)).as(url).isTrue();
    }

    // Feature: 02-mvp-auth-catalog, Property 11: Cloudinary URL validation
    @Property(tries = 500)
    void everyMutationClassIsRejected(@ForAll("cloudNames") String cloud,
                                      @ForAll("cloudNames") String other,
                                      @ForAll("segmentLists") List<String> segs,
                                      @ForAll("queries") String query,
                                      @ForAll("segments") String seg) {
        CloudinaryImageUrlValidator v = new CloudinaryImageUrlValidator(cloud);
        String path = "/" + cloud + "/image/upload/" + String.join("/", segs) + query;
        String tail = String.join("/", segs) + query;

        assertThat(v.isValid(valid(cloud, segs, query))).isTrue();

        List<String> mutated = new java.util.ArrayList<>();
        // another cloud name, a prefix of it, an extension of it, different case
        if (!other.equals(cloud)) {
            mutated.add("https://" + HOST + "/" + other + "/image/upload/" + tail);
        }
        mutated.add("https://" + HOST + "/" + cloud.substring(0, cloud.length() - 1) + "/image/upload/" + tail);
        mutated.add("https://" + HOST + "/" + cloud + "x/image/upload/" + tail);
        if (!swapCase(cloud).equals(cloud)) {
            mutated.add("https://" + HOST + "/" + swapCase(cloud) + "/image/upload/" + tail);
        }
        // host tricks
        mutated.add("https://" + HOST + ".evil.com" + path);
        mutated.add("https://evil.com" + path);
        mutated.add("https://user@" + HOST + path);
        mutated.add("https://user:pw@" + HOST + path);
        mutated.add("https://" + HOST + ":443" + path);
        mutated.add("https://" + HOST + ":8443" + path);
        mutated.add("https://" + HOST + "." + path);
        // schemes
        mutated.add("http://" + HOST + path);
        mutated.add("ftp://" + HOST + path);
        // fragment
        mutated.add("https://" + HOST + path + "#" + seg);
        mutated.add("https://" + HOST + path + "#");
        // dot segments, raw and encoded
        mutated.add("https://" + HOST + "/" + cloud + "/image/upload/" + seg + "/../" + tail);
        mutated.add("https://" + HOST + "/" + cloud + "/image/upload/../" + tail);
        mutated.add("https://" + HOST + "/" + cloud + "/image/upload/%2e%2e/" + tail);
        mutated.add("https://" + HOST + "/" + cloud + "/image/upload/%2E%2E/" + tail);
        mutated.add("https://" + HOST + "/" + cloud + "/image/upload/.%2E/" + tail);
        mutated.add("https://" + HOST + "/" + cloud + "/image/upload/%2e./" + tail);
        mutated.add("https://" + HOST + "/" + cloud + "/image/upload/" + seg + "/%2e%2e");
        // backslash, raw and encoded
        mutated.add("https://" + HOST + "/" + cloud + "/image/upload/" + seg + "\\" + tail);
        mutated.add("https://" + HOST + "/" + cloud + "/image/upload/" + seg + "%5C" + tail);
        mutated.add("https://" + HOST + "/" + cloud + "/image/upload/" + seg + "%5c" + tail);
        mutated.add("https://" + HOST + "\\" + cloud + "/image/upload/" + tail);
        // missing segment or wrong fixed segments
        mutated.add("https://" + HOST + "/" + cloud + "/image/upload/");
        mutated.add("https://" + HOST + "/" + cloud + "/image/upload");
        mutated.add("https://" + HOST + "/" + cloud + "/image/upload/?" + seg + "=1");
        mutated.add("https://" + HOST + "/" + cloud + "/image/upload//" + tail);
        mutated.add("https://" + HOST + "/" + cloud + "/image/upload/" + seg + "//" + seg);
        mutated.add("https://" + HOST + "/" + cloud + "/video/upload/" + tail);
        mutated.add("https://" + HOST + "/" + cloud + "/image/fetch/" + tail);
        mutated.add("https://" + HOST + "/image/upload/" + tail);
        // over 2,048 characters
        String pad = "a".repeat(2049);
        mutated.add("https://" + HOST + "/" + cloud + "/image/upload/" + pad);
        mutated.add("https://" + HOST + path + "?" + pad);
        // empty and null
        mutated.add("");

        for (String url : mutated) {
            assertThat(v.isValid(url)).as(url.length() > 200 ? url.substring(0, 200) : url).isFalse();
        }
        assertThat(v.isValid(null)).isFalse();
    }

    // Feature: 02-mvp-auth-catalog, Property 11: Cloudinary URL validation
    @Property(tries = 500)
    void lengthBoundaryIsExactly2048(@ForAll("cloudNames") String cloud) {
        CloudinaryImageUrlValidator v = new CloudinaryImageUrlValidator(cloud);
        String base = "https://" + HOST + "/" + cloud + "/image/upload/";
        String atLimit = base + "a".repeat(2048 - base.length());
        assertThat(atLimit).hasSize(2048);
        assertThat(v.isValid(atLimit)).isTrue();
        assertThat(v.isValid(atLimit + "a")).isFalse();
    }
}
