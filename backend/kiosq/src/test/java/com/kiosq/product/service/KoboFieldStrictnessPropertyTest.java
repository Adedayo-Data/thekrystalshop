package com.kiosq.product.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.product.dto.ValidatedProduct;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

import java.math.BigInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Property 9 of 02-mvp-auth-catalog: kobo fields accept only JSON integers in range.
 * <p>
 * <b>Validates: Requirements 6.4, 6.6, 13.3, 14.1</b>
 */
class KoboFieldStrictnessPropertyTest {

    private static final long MAX_ORDER = 5_000_000L;
    private static final String CLOUD = "democloud";
    private static final String IMAGE = "https://res.cloudinary.com/" + CLOUD + "/image/upload/a.jpg";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final ProductInputValidator validator =
            new ProductInputValidator(MAX_ORDER, new CloudinaryImageUrlValidator(CLOUD));

    /** A raw JSON literal and whether it is an integral number that fits a long (null value if not). */
    record Raw(String json, Long integral, boolean isNull) {}

    @Provide
    Arbitrary<Raw> rawValues() {
        Arbitrary<Raw> longs = Arbitraries.oneOf(
                Arbitraries.longs().between(-10, 10),
                Arbitraries.longs().between(1, MAX_ORDER + 10),
                Arbitraries.longs().between(MAX_ORDER - 5, MAX_ORDER + 5),
                Arbitraries.longs()
        ).map(v -> new Raw(Long.toString(v), v, false));
        Arbitrary<Raw> decimals = Arbitraries.of("100.0", "1e3", "1E3", "5.5", "0.0", "-1.0", "1.0e2", "2e0", "100.00")
                .map(s -> new Raw(s, null, false));
        Arbitrary<Raw> strings = Arbitraries.of("\"100\"", "\"\"", "\"1e3\"", "\"abc\"", "\"100.0\"")
                .map(s -> new Raw(s, null, false));
        Arbitrary<Raw> others = Arbitraries.of("true", "false", "[]", "[100]", "{}", "{\"a\":1}")
                .map(s -> new Raw(s, null, false));
        Arbitrary<Raw> nulls = Arbitraries.just(new Raw("null", null, true));
        Arbitrary<Raw> huge = Arbitraries.bigIntegers()
                .between(BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE),
                        BigInteger.TEN.pow(30))
                .map(b -> new Raw(b.toString(), null, false));
        Arbitrary<Raw> hugeNegative = Arbitraries.bigIntegers()
                .between(BigInteger.TEN.pow(30).negate(),
                        BigInteger.valueOf(Long.MIN_VALUE).subtract(BigInteger.ONE))
                .map(b -> new Raw(b.toString(), null, false));
        return Arbitraries.frequencyOf(
                net.jqwik.api.Tuple.of(4, longs), net.jqwik.api.Tuple.of(2, decimals),
                net.jqwik.api.Tuple.of(1, strings), net.jqwik.api.Tuple.of(1, others),
                net.jqwik.api.Tuple.of(1, nulls), net.jqwik.api.Tuple.of(1, huge),
                net.jqwik.api.Tuple.of(1, hugeNegative));
    }

    private JsonNode body(String asking, String floor) throws Exception {
        StringBuilder sb = new StringBuilder("{\"name\":\"Bag\",\"imageUrl\":\"" + IMAGE + "\"");
        if (asking != null) {
            sb.append(",\"askingPriceKobo\":").append(asking);
        }
        if (floor != null) {
            sb.append(",\"floorPriceKobo\":").append(floor);
        }
        return MAPPER.readTree(sb.append('}').toString());
    }

    private static void assertRejected(Runnable call, String field) {
        try {
            call.run();
        } catch (ApiException e) {
            assertThat(e.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
            assertThat(e.getMessage()).startsWith(field + " ");
            return;
        }
        throw new AssertionError("Expected rejection of " + field);
    }

    @Property(tries = 500)
    void askingPriceAcceptedOnlyForIntegersInRange(@ForAll("rawValues") Raw raw) throws Exception {
        JsonNode node = body(raw.json(), null);
        boolean valid = raw.integral() != null && raw.integral() > 0 && raw.integral() <= MAX_ORDER;
        if (valid) {
            ValidatedProduct v = validator.validate(node, "", false);
            assertThat(v.askingPriceKobo()).isEqualTo(raw.integral());
            assertThat(v.floorPriceKobo()).isEqualTo(raw.integral());
        } else {
            assertRejected(() -> validator.validate(node, "", false), "askingPriceKobo");
        }
    }

    @Property(tries = 500)
    void floorPriceAcceptedOnlyForIntegersUpToAsking(@ForAll("rawValues") Raw raw,
                                                     @ForAll("askings") long asking) throws Exception {
        JsonNode node = body(Long.toString(asking), raw.json());
        boolean absent = raw.isNull();
        boolean valid = absent || (raw.integral() != null && raw.integral() > 0 && raw.integral() <= asking);
        if (valid) {
            ValidatedProduct v = validator.validate(node, "", false);
            assertThat(v.askingPriceKobo()).isEqualTo(asking);
            assertThat(v.floorPriceKobo()).isEqualTo(absent ? asking : raw.integral());
        } else {
            assertRejected(() -> validator.validate(node, "", false), "floorPriceKobo");
        }
    }

    @Provide
    Arbitrary<Long> askings() {
        return Arbitraries.oneOf(
                Arbitraries.longs().between(1, 20),
                Arbitraries.longs().between(1, MAX_ORDER),
                Arbitraries.just(MAX_ORDER));
    }

    @Property(tries = 500)
    void missingAskingPriceIsRejected(@ForAll("askings") long ignored) throws Exception {
        JsonNode node = body(null, null);
        assertRejected(() -> validator.validate(node, "", false), "askingPriceKobo");
    }
}
