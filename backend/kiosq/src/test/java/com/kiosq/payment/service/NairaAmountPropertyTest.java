package com.kiosq.payment.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kiosq.payment.client.InitiationRequestBodyWriter;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class NairaAmountPropertyTest {

    private static final Pattern DIGITS = Pattern.compile("^(0|[1-9][0-9]*)\\.[0-9]{2}$");
    private static final Pattern AMOUNT_TOKEN = Pattern.compile("\"amount\":([^,}]*)[,}]");
    private static final Pattern BARE_NUMBER = Pattern.compile("^[0-9]+\\.[0-9]{2}$");

    @Provide
    Arbitrary<Long> kobo() {
        Arbitrary<Long> edges = Arbitraries.of(0L, 1L, 99L, 100L, 101L, 5_000_000L, Long.MAX_VALUE,
                Long.MAX_VALUE - 1);
        Arbitrary<Long> small = Arbitraries.longs().between(0L, 10_000_000L);
        Arbitrary<Long> any = Arbitraries.longs().between(0L, Long.MAX_VALUE);
        return Arbitraries.frequencyOf(
                net.jqwik.api.Tuple.of(2, edges),
                net.jqwik.api.Tuple.of(4, small),
                net.jqwik.api.Tuple.of(4, any));
    }

    // Feature: order-lifecycle-escrow, Property 27: Kobo to naira round trip
    // Validates: Requirements 16.13, 17.2, 17.18
    @Property(tries = 1000)
    void koboToNairaRoundTrip(@ForAll("kobo") long kobo) {
        String digits = NairaAmount.fromKobo(kobo);
        assertTrue(DIGITS.matcher(digits).matches(), digits);
        assertEquals(kobo, NairaAmount.toKobo(new BigDecimal(digits)));

        String body = InitiationRequestBodyWriter.write("ref-1", kobo, "NGN", "https://x.test/r",
                "Buyer", "08000000000", "order-0a1b2c3d4e5f@usekiosq.shop");
        Matcher m = AMOUNT_TOKEN.matcher(body);
        assertTrue(m.find(), body);
        String token = m.group(1);
        assertTrue(BARE_NUMBER.matcher(token).matches(), token);
        assertEquals(digits, token);
        String[] parts = token.split("\\.");
        BigInteger back = new BigInteger(parts[0]).multiply(BigInteger.valueOf(100))
                .add(new BigInteger(parts[1]));
        assertEquals(BigInteger.valueOf(kobo), back);
    }

    // Feature: order-lifecycle-escrow, Property 27: Kobo to naira round trip (rejections)
    // Validates: Requirements 16.13, 17.2, 17.18
    @Property(tries = 1000)
    void toKoboRejectsInvalidValues(@ForAll("kobo") long kobo,
            @ForAll @net.jqwik.api.constraints.IntRange(min = 3, max = 6) int scale,
            @ForAll @net.jqwik.api.constraints.IntRange(min = 1, max = 9) int lastDigit,
            @ForAll @net.jqwik.api.constraints.LongRange(min = 1, max = 1_000_000_000L) long extra) {
        // more than two fractional digits (last digit non-zero so it is not a trailing zero)
        BigDecimal fractional = new BigDecimal(BigInteger.valueOf(kobo).multiply(BigInteger.TEN).add(
                BigInteger.valueOf(lastDigit)), scale);
        assertThrows(IllegalArgumentException.class, () -> NairaAmount.toKobo(fractional));

        // negative
        BigDecimal negative = BigDecimal.valueOf(kobo + 1, 2).negate();
        assertThrows(IllegalArgumentException.class, () -> NairaAmount.toKobo(negative));
        assertThrows(IllegalArgumentException.class, () -> NairaAmount.fromKobo(-(kobo + 1) == 0 ? -1 : -(kobo + 1)));

        // above Long.MAX_VALUE kobo
        BigDecimal tooBig = new BigDecimal(BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.valueOf(extra)), 2);
        assertThrows(IllegalArgumentException.class, () -> NairaAmount.toKobo(tooBig));
    }
}
