package com.kiosq.product.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.product.dto.ValidatedProduct;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

import java.math.BigInteger;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Property 8 of 02-mvp-auth-catalog. Each field is generated as a JSON node together with a verdict
 * decided at generation time. The oracle then walks the fields in the documented order and
 * predicts either the stored values or the first failing field. It shares no code with
 * ProductInputValidator.
 * <p>
 * <b>Validates: Requirements 6.1, 6.2, 6.7, 7.5, 8.4, 14.1</b>
 */
class ProductInputValidatorPropertyTest {

    private static final long MAX = 5_000_000L;
    private static final String CLOUD = "kiosq-test";
    private static final String URL_PREFIX = "https://res.cloudinary.com/" + CLOUD + "/image/upload/";
    private static final JsonNodeFactory F = JsonNodeFactory.instance;
    private static final String[] UNITS = {"a", "\u00e9", "\uD83D\uDE00", "\u5B57", "Z", "7"};

    private final ProductInputValidator validator =
            new ProductInputValidator(MAX, new CloudinaryImageUrlValidator(CLOUD));

    /** node == null means the key is absent. expected is what a valid input is stored as. */
    record Field(JsonNode node, boolean ok, Object expected) {}

    enum FloorKind { ABSENT, NULL, EQUAL, ONE, MID, ABOVE, ZERO, NEGATIVE, STRING, DECIMAL, BOOL }

    enum ActiveKind { ABSENT, NULL, TRUE, FALSE, STRING, NUMBER, ARRAY }

    private static String units(int count, int seed) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            sb.append(UNITS[Math.floorMod(i + seed, UNITS.length)]);
        }
        return sb.toString();
    }

    private static Field bad(JsonNode n) {
        return new Field(n, false, null);
    }

    // ---- generators ----

    @Provide
    Arbitrary<Field> names() {
        Arbitrary<String> pad = Arbitraries.of("", " ", "\t", "  \n", "\u2003");
        Arbitrary<Field> text = Combinators.combine(
                Arbitraries.of(0, 1, 2, 50, 149, 150, 151, 152, 300),
                Arbitraries.integers().between(0, 5), pad, pad).as((n, seed, l, r) -> {
            String core = units(n, seed);
            int cp = core.codePointCount(0, core.length());
            return new Field(F.textNode(l + core + r), cp >= 1 && cp <= 150, core);
        });
        return Arbitraries.oneOf(List.of(
                text, text,
                Arbitraries.just(bad(null)),
                Arbitraries.just(bad(F.nullNode())),
                Arbitraries.just(bad(F.numberNode(42))),
                Arbitraries.just(bad(F.booleanNode(true))),
                Arbitraries.just(bad(F.arrayNode())),
                Arbitraries.just(bad(F.textNode(""))),
                Arbitraries.just(bad(F.textNode(" \t\n ")))));
    }

    @Provide
    Arbitrary<Field> descriptions() {
        Arbitrary<Field> text = Combinators.combine(
                Arbitraries.of(0, 1, 100, 1999, 2000, 2001, 2500),
                Arbitraries.integers().between(0, 5),
                Arbitraries.of("", "  ")).as((n, seed, pad) -> {
            String s = pad + units(n, seed) + pad;
            int cp = s.codePointCount(0, s.length());
            return new Field(F.textNode(s), cp <= 2000, s);
        });
        return Arbitraries.oneOf(List.of(
                text, text,
                Arbitraries.just(new Field(null, true, "")),
                Arbitraries.just(new Field(F.nullNode(), true, "")),
                Arbitraries.just(bad(F.numberNode(5))),
                Arbitraries.just(bad(F.booleanNode(false))),
                Arbitraries.just(bad(F.objectNode()))));
    }

    @Provide
    Arbitrary<Field> imageUrls() {
        Arbitrary<String> segs = Arbitraries.strings().withChars("abcdefXYZ0189_-").ofMinLength(1).ofMaxLength(20);
        Arbitrary<Field> valid = Combinators.combine(segs, Arbitraries.of("", "?v=1", "?a=b&c=d"))
                .as((s, q) -> {
                    String u = URL_PREFIX + s + ".jpg" + q;
                    return new Field(F.textNode(u), true, u);
                });
        String exactly2048 = URL_PREFIX + "a".repeat(2048 - URL_PREFIX.length());
        String tooLong = URL_PREFIX + "a".repeat(2049 - URL_PREFIX.length());
        Arbitrary<Field> invalidText = Arbitraries.of(
                "", "not a url",
                "https://res.cloudinary.com/other-cloud/image/upload/a.jpg",
                "http://res.cloudinary.com/" + CLOUD + "/image/upload/a.jpg",
                "https://res.cloudinary.com.evil.com/" + CLOUD + "/image/upload/a.jpg",
                "https://res.cloudinary.com/" + CLOUD + "/image/upload/",
                "https://res.cloudinary.com/" + CLOUD + "/image/upload/../a.jpg",
                URL_PREFIX + "a.jpg#frag",
                tooLong).map(s -> bad(F.textNode(s)));
        return Arbitraries.oneOf(List.of(
                valid, valid,
                Arbitraries.just(new Field(F.textNode(exactly2048), true, exactly2048)),
                invalidText,
                Arbitraries.just(bad(null)),
                Arbitraries.just(bad(F.nullNode())),
                Arbitraries.just(bad(F.numberNode(1)))));
    }

    @Provide
    Arbitrary<Field> askingPrices() {
        Arbitrary<Field> inRange = Arbitraries.oneOf(
                Arbitraries.longs().between(1, MAX),
                Arbitraries.of(1L, 2L, MAX - 1, MAX))
                .map(v -> new Field(F.numberNode(v), true, v));
        return Arbitraries.oneOf(List.of(
                inRange, inRange,
                Arbitraries.of(0L, -1L, MAX + 1, Long.MIN_VALUE, Long.MAX_VALUE).map(v -> bad(F.numberNode(v))),
                Arbitraries.just(bad(F.numberNode(BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE)))),
                Arbitraries.just(bad(F.numberNode(100.0))),
                Arbitraries.just(bad(F.numberNode(1e3))),
                Arbitraries.just(bad(F.numberNode(new java.math.BigDecimal("100.5")))),
                Arbitraries.just(bad(F.textNode("1000"))),
                Arbitraries.just(bad(F.booleanNode(true))),
                Arbitraries.just(bad(F.nullNode())),
                Arbitraries.just(bad(F.arrayNode())),
                Arbitraries.just(bad(null))));
    }

    @Provide
    Arbitrary<String> prefixes() {
        return Arbitraries.oneOf(
                Arbitraries.just(""),
                Arbitraries.integers().between(0, 19).map(i -> "products[" + i + "]."));
    }

    // ---- property ----

    // Feature: 02-mvp-auth-catalog, Property 8: Product input validation accepts exactly the valid inputs
    @Property(tries = 500)
    void validatorAgreesWithIndependentOracle(
            @ForAll("names") Field name,
            @ForAll("descriptions") Field description,
            @ForAll("imageUrls") Field image,
            @ForAll("askingPrices") Field asking,
            @ForAll FloorKind floorKind,
            @ForAll ActiveKind activeKind,
            @ForAll boolean allowActive,
            @ForAll("prefixes") String prefix,
            @ForAll long floorSeed) {

        // Floor is generated relative to the asking price (or 1000 when the asking price is unusable).
        long a = asking.ok() ? (Long) asking.expected() : 1000L;
        JsonNode floorNode;
        boolean floorOk;
        long floorExpected = a;
        switch (floorKind) {
            case ABSENT -> { floorNode = null; floorOk = true; }
            case NULL -> { floorNode = F.nullNode(); floorOk = true; }
            case EQUAL -> { floorNode = F.numberNode(a); floorOk = true; floorExpected = a; }
            case ONE -> { floorNode = F.numberNode(1L); floorOk = true; floorExpected = 1L; }
            case MID -> {
                long v = 1 + Math.floorMod(floorSeed, a);
                floorNode = F.numberNode(v); floorOk = true; floorExpected = v;
            }
            case ABOVE -> { floorNode = F.numberNode(a + 1); floorOk = false; }
            case ZERO -> { floorNode = F.numberNode(0L); floorOk = false; }
            case NEGATIVE -> { floorNode = F.numberNode(-5L); floorOk = false; }
            case STRING -> { floorNode = F.textNode(String.valueOf(a)); floorOk = false; }
            case DECIMAL -> { floorNode = F.numberNode(1.5d); floorOk = false; }
            default -> { floorNode = F.booleanNode(false); floorOk = false; }
        }

        JsonNode activeNode;
        boolean activeOk = true;
        Boolean activeExpected = null;
        switch (activeKind) {
            case ABSENT -> activeNode = null;
            case NULL -> activeNode = F.nullNode();
            case TRUE -> { activeNode = F.booleanNode(true); activeExpected = true; }
            case FALSE -> { activeNode = F.booleanNode(false); activeExpected = false; }
            case STRING -> { activeNode = F.textNode("true"); activeOk = false; }
            case NUMBER -> { activeNode = F.numberNode(1); activeOk = false; }
            default -> { activeNode = F.arrayNode(); activeOk = false; }
        }
        if (!allowActive) {
            activeOk = true;
            activeExpected = null;
        }

        ObjectNode body = F.objectNode();
        put(body, "name", name.node());
        put(body, "description", description.node());
        put(body, "imageUrl", image.node());
        put(body, "askingPriceKobo", asking.node());
        put(body, "floorPriceKobo", floorNode);
        put(body, "active", activeNode);
        body.put("id", "11111111-1111-1111-1111-111111111111");
        body.put("sellerId", "22222222-2222-2222-2222-222222222222");
        body.put("createdAt", "2020-01-01T00:00:00Z");

        // Oracle: first failing field in the documented order.
        String[] order = {"name", "description", "imageUrl", "askingPriceKobo", "floorPriceKobo", "active"};
        boolean[] verdicts = {name.ok(), description.ok(), image.ok(), asking.ok(), floorOk, activeOk};
        String firstFailing = null;
        for (int i = 0; i < order.length; i++) {
            if (!verdicts[i]) {
                firstFailing = order[i];
                break;
            }
        }

        Throwable thrown = catchThrowable(() -> validator.validate(body, prefix, allowActive));

        if (firstFailing == null) {
            assertThat(thrown).isNull();
            ValidatedProduct got = validator.validate(body, prefix, allowActive);
            assertThat(got.name()).isEqualTo(name.expected());
            assertThat(got.description()).isEqualTo(description.expected());
            assertThat(got.imageUrl()).isEqualTo(image.expected());
            assertThat(got.askingPriceKobo()).isEqualTo((Long) asking.expected());
            assertThat(got.floorPriceKobo()).isEqualTo(floorExpected);
            assertThat(got.active()).isEqualTo(activeExpected);
        } else {
            assertThat(thrown).isInstanceOf(ApiException.class);
            ApiException ex = (ApiException) thrown;
            assertThat(ex.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
            assertThat(ex.getMessage()).startsWith(prefix + firstFailing + " ");
        }
    }

    // Feature: 02-mvp-auth-catalog, Property 8: Product input validation accepts exactly the valid inputs
    @Property(tries = 500)
    void nonObjectItemsAreRejectedWithThePrefix(@ForAll("prefixes") String prefix, @ForAll boolean allowActive,
                                               @ForAll("nonObjects") JsonNode item) {
        Throwable thrown = catchThrowable(() -> validator.validate(item, prefix, allowActive));
        assertThat(thrown).isInstanceOf(ApiException.class);
        ApiException ex = (ApiException) thrown;
        assertThat(ex.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThat(ex.getMessage()).startsWith(prefix);
    }

    @Provide
    Arbitrary<JsonNode> nonObjects() {
        return Arbitraries.of(F.nullNode(), F.arrayNode(), F.textNode("x"), F.numberNode(3), F.booleanNode(true));
    }

    private static void put(ObjectNode body, String key, JsonNode node) {
        if (node != null) {
            body.set(key, node);
        }
    }
}
