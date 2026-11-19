package com.kiosq.order.service;

import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;

/** Pure fee maths. All amounts are kobo. */
public final class FeeCalculator {

    private static final long BPS_DIVISOR = 10_000L;

    private FeeCalculator() {
    }

    public static Fees calculate(long itemPriceKobo, FeeConfig cfg) {
        if (itemPriceKobo < 0 || cfg.buyerFeeBps() < 0 || cfg.buyerFeeBps() > BPS_DIVISOR
                || cfg.sellerFeeBps() < 0 || cfg.sellerFeeBps() > BPS_DIVISOR || cfg.minFeeKobo() < 0) {
            throw new ApiException(ErrorCode.INVALID_FEE_CONFIGURATION);
        }
        long buyer = fee(itemPriceKobo, cfg.buyerFeeBps(), cfg.minFeeKobo());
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

    /** floor(price * bps / 10000) without overflow, raised to min only when bps is above 0. */
    static long fee(long price, int bps, long min) {
        if (bps == 0) {
            return 0;
        }
        long calc = (price / BPS_DIVISOR) * bps + ((price % BPS_DIVISOR) * bps) / BPS_DIVISOR;
        return Math.max(calc, min);
    }
}
