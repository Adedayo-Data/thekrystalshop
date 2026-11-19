package com.kiosq.common;

import com.kiosq.order.service.FeeConfig;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

/**
 * Fee and limit settings from {@code kiosq.fees.*}, all in kobo or basis points. Validated at startup: a bad
 * value stops the application and the error names the property (for example kiosq.fees.buyerFeeBps).
 */
@Component
@Validated
@ConfigurationProperties(prefix = "kiosq.fees")
public class FeeProperties {

    @Min(0)
    @Max(10_000)
    private int buyerFeeBps = 0;

    @Min(0)
    @Max(10_000)
    private int sellerFeeBps = 0;

    @Min(0)
    private long minFeeKobo = 0;

    @Min(0)
    private long maxOrderKobo = 5_000_000;

    public FeeConfig toFeeConfig() {
        return new FeeConfig(buyerFeeBps, sellerFeeBps, minFeeKobo);
    }

    public int getBuyerFeeBps() { return buyerFeeBps; }
    public void setBuyerFeeBps(int buyerFeeBps) { this.buyerFeeBps = buyerFeeBps; }
    public int getSellerFeeBps() { return sellerFeeBps; }
    public void setSellerFeeBps(int sellerFeeBps) { this.sellerFeeBps = sellerFeeBps; }
    public long getMinFeeKobo() { return minFeeKobo; }
    public void setMinFeeKobo(long minFeeKobo) { this.minFeeKobo = minFeeKobo; }
    public long getMaxOrderKobo() { return maxOrderKobo; }
    public void setMaxOrderKobo(long maxOrderKobo) { this.maxOrderKobo = maxOrderKobo; }
}
