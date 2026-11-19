package com.kiosq.payment.service;

import java.math.BigDecimal;

/** Pure kobo/naira conversion. Integer arithmetic only; no double or float. */
public final class NairaAmount {

    private NairaAmount() {
    }

    /**
     * Decimal digits for a kobo amount, always with two decimals.
     * 150050 gives "1500.50", 99 gives "0.99", 0 gives "0.00".
     */
    public static String fromKobo(long kobo) {
        if (kobo < 0) {
            throw new IllegalArgumentException("Amount must not be negative");
        }
        long naira = Math.floorDiv(kobo, 100L);
        long rest = Math.floorMod(kobo, 100L);
        return naira + "." + (rest < 10 ? "0" : "") + rest;
    }

    /**
     * Exact conversion of a naira value to kobo. Rejects negatives, more than two
     * decimal places and values that do not fit a long.
     */
    public static long toKobo(BigDecimal naira) {
        if (naira == null) {
            throw new IllegalArgumentException("Amount is missing");
        }
        if (naira.signum() < 0) {
            throw new IllegalArgumentException("Amount must not be negative");
        }
        BigDecimal normalised = naira.signum() == 0 ? BigDecimal.ZERO : naira.stripTrailingZeros();
        if (normalised.scale() > 2) {
            throw new IllegalArgumentException("Amount has more than two decimal places");
        }
        try {
            return normalised.movePointRight(2).longValueExact();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("Amount is too large", e);
        }
    }
}
