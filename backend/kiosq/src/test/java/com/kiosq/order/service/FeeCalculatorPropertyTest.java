package com.kiosq.order.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import java.math.BigInteger;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tuple;
import org.junit.jupiter.api.Test;

class FeeCalculatorPropertyTest {

    private static final BigInteger DIVISOR = BigInteger.valueOf(10_000);
    private static final BigInteger LONG_MAX = BigInteger.valueOf(Long.MAX_VALUE);

    @Provide
    Arbitrary<Long> prices() {
        Arbitrary<Long> edges = Arbitraries.of(0L, 1L, 9_999L, 10_000L, 10_001L, Long.MAX_VALUE,
                Long.MAX_VALUE - 1, Long.MAX_VALUE - 10_000L, Long.MAX_VALUE / 2);
        Arbitrary<Long> small = Arbitraries.longs().between(0L, 10_000_000L);
        Arbitrary<Long> any = Arbitraries.longs().between(0L, Long.MAX_VALUE);
        return Arbitraries.frequencyOf(Tuple.of(2, edges), Tuple.of(4, small), Tuple.of(4, any));
    }

    @Provide
    Arbitrary<FeeConfig> configs() {
        Arbitrary<Integer> bps = Arbitraries.frequencyOf(
                Tuple.of(2, Arbitraries.of(0, 1, 9_999, 10_000)),
                Tuple.of(1, Arbitraries.just(0)),
                Tuple.of(4, Arbitraries.integers().between(0, 10_000)));
        Arbitrary<Long> min = Arbitraries.frequencyOf(
                Tuple.of(2, Arbitraries.of(0L, 1L, 1_000_000L)),
                Tuple.of(4, Arbitraries.longs().between(0L, 1_000_000L)));
        return Combinators.combine(bps, bps, min).as(FeeConfig::new);
    }

    private static BigInteger expectedFee(long price, int bps, long min) {
        if (bps == 0) {
            return BigInteger.ZERO;
        }
        BigInteger calc = BigInteger.valueOf(price).multiply(BigInteger.valueOf(bps)).divide(DIVISOR);
        return calc.max(BigInteger.valueOf(min));
    }

    /** The buyer fee is raised to the next 100 kobo when above 0. */
    private static BigInteger expectedBuyerFee(long price, int bps, long min) {
        BigInteger raw = expectedFee(price, bps, min);
        if (raw.signum() == 0) {
            return raw;
        }
        BigInteger hundred = BigInteger.valueOf(100);
        return raw.add(BigInteger.valueOf(99)).divide(hundred).multiply(hundred);
    }

    // Feature: order-lifecycle-escrow, Property 3: Fee calculation is exact, bounded and reconciles
    // **Validates: Requirements 2.3, 4.10, 12.10, 14.3, 14.4, 14.5, 14.6, 14.9, 16.1, 16.9**
    @Property(tries = 1000)
    void feeCalculationIsExactBoundedAndReconciles(@ForAll("prices") long price, @ForAll("configs") FeeConfig cfg) {
        BigInteger p = BigInteger.valueOf(price);
        BigInteger buyer = expectedBuyerFee(price, cfg.buyerFeeBps(), cfg.minFeeKobo());
        BigInteger seller = expectedFee(price, cfg.sellerFeeBps(), cfg.minFeeKobo());
        boolean shouldReject = seller.compareTo(p) > 0 || p.add(buyer).compareTo(LONG_MAX) > 0;

        if (shouldReject) {
            try {
                FeeCalculator.calculate(price, cfg);
                throw new AssertionError("expected rejection for price=" + price + " cfg=" + cfg);
            } catch (ApiException e) {
                assertThat(e.getCode()).isEqualTo(ErrorCode.INVALID_FEE_CONFIGURATION);
            }
            return;
        }

        Fees f = FeeCalculator.calculate(price, cfg);
        assertThat(f.itemPrice()).isEqualTo(price);
        assertThat(f.buyerFee()).isGreaterThanOrEqualTo(0L).isEqualTo(buyer.longValueExact());
        assertThat(f.sellerFee()).isGreaterThanOrEqualTo(0L).isEqualTo(seller.longValueExact());
        assertThat(f.total()).isEqualTo(p.add(buyer).longValueExact());
        assertThat(f.payout()).isGreaterThanOrEqualTo(0L).isEqualTo(p.subtract(seller).longValueExact());
        assertThat(BigInteger.valueOf(f.payout()).add(BigInteger.valueOf(f.sellerFee()))).isEqualTo(p);
        if (cfg.buyerFeeBps() == 0) {
            assertThat(f.buyerFee()).isZero();
        }
        if (f.buyerFee() > 0) {
            assertThat(f.buyerFee() % 100).isZero();
            assertThat(f.total() % 100).isEqualTo(price % 100);
        }
        if (cfg.sellerFeeBps() == 0) {
            assertThat(f.sellerFee()).isZero();
        }
    }

    @Test
    void sevenThousandFiveHundredNairaAtTwoAndAHalfPercentRoundsUpToWholeNaira() {
        Fees f = FeeCalculator.calculate(750_000L, new FeeConfig(250, 0, 10_000L));
        assertThat(f.buyerFee()).isEqualTo(18_800L);
        assertThat(f.total()).isEqualTo(768_800L);
        assertThat(f.payout()).isEqualTo(750_000L);
    }

    @Test
    void minimumFeeStillApplies() {
        Fees f = FeeCalculator.calculate(100_000L, new FeeConfig(250, 0, 10_000L));
        assertThat(f.buyerFee()).isEqualTo(10_000L);
        assertThat(f.total()).isEqualTo(110_000L);
    }

    @Test
    void exactWholeNairaFeeIsNotRaised() {
        Fees f = FeeCalculator.calculate(5_000_000L, new FeeConfig(250, 0, 10_000L));
        assertThat(f.buyerFee()).isEqualTo(125_000L);
    }
}
