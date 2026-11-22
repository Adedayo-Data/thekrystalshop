package com.kiosq.order.service;

import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;

/** Pure fee maths. All amounts are kobo. The buyer fee is rounded up to a whole naira when above 0. */
public final class FeeCalculator {

    private static final long BPS_DIVISOR = 10_000L;

    private FeeCalculator() {
    }

    public static Fees calculate(long itemPriceKobo, FeeConfig cfg) {
        if (itemPriceKobo < 0 || cfg.buyerFeeBps() < 0 || cfg.buyerFeeBps() > BPS_DIVISOR
                || cfg.sellerFeeBps() < 0 || cfg.sellerFeeBps() > BPS_DIVISOR || cfg.minFeeKobo() < 0) {
            throw new ApiException(ErrorCode.INVALID_FEE_CONFIGURATION);
        }
        long buyer = roundUpToWholeNaira(fee(itemPriceKobo, cfg.buyerFeeBps(), cfg.minFeeKobo()));
        long seller = fee(itemPriceKobo, cfg.sellerFeeBps(), cfg.minFeeKobo());
        if (seller > itemPriceKobo) {
            throw new ApiException(ErrorCode.INVALID_FEE_CONFIGURATION);
        }
        long total;
        try {
            total = Math.addExact(itemPriceKobo, buyer);
        } catch (ArithmeticException e) {
            throw new ApiException(ErrorCode.INVALID_FEE_CONFIGURATION);
        }
        return new Fees(itemPriceKobo, buyer, seller, total, itemPriceKobo - seller);
    }

    /**
     * Raises a buyer fee above 0 to the next whole naira (100 kobo), so the buyer's total never has kobo digits and
     * a bank transfer matches exactly. A fee of 0 stays 0.
     */
    static long roundUpToWholeNaira(long feeKobo) {
        if (feeKobo <= 0) {
            return feeKobo;
        }
        try {
            return Math.multiplyExact(Math.addExact(feeKobo, 99L) / 100L, 100L);
        } catch (ArithmeticException e) {
            throw new ApiException(ErrorCode.INVALID_FEE_CONFIGURATION);
        }
    }

    /** floor(price * bps / 10000) without overflow, raised to min only when bps is above 0. */
    static long fee(long price, int bps, long min) {
        if (bps == 0) {
            return 0;
        }
        long calc = (price / BPS_DIVISOR) * bps + ((price % BPS_DIVISOR) * bps) / BPS_DIVISOR;
        return Math.max(calc, min);
    }
}
