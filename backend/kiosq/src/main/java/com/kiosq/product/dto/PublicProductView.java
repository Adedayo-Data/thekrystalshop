package com.kiosq.product.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.kiosq.order.service.FeeCalculator;
import com.kiosq.order.service.FeeConfig;
import com.kiosq.order.service.Fees;
import java.util.UUID;

/**
 * What a buyer may see. It has no floor price field, by design. {@code sellerStoreName} is omitted when null;
 * {@code description} is still written as null. {@code buyerFeeKobo} and {@code totalKobo} are the Buyer Protection
 * fee and the amount the buyer would pay, computed on the server with the same calculator that prices an order.
 */
public record PublicProductView(UUID id, String name, String description, String imageUrl, long priceKobo,
                                @JsonInclude(JsonInclude.Include.NON_NULL) String sellerStoreName,
                                long buyerFeeKobo, long totalKobo) {

    /** Used by the repository query. The fee fields are filled in by {@link #withFees}. */
    public PublicProductView(UUID id, String name, String description, String imageUrl, long priceKobo,
                             String sellerStoreName) {
        this(id, name, description, imageUrl, priceKobo, sellerStoreName, 0L, priceKobo);
    }

    public PublicProductView(UUID id, String name, String description, String imageUrl, long priceKobo) {
        this(id, name, description, imageUrl, priceKobo, null, 0L, priceKobo);
    }

    /** Same product with the fee and total worked out by {@link FeeCalculator}. */
    public PublicProductView withFees(FeeConfig config) {
        Fees fees = FeeCalculator.calculate(priceKobo, config);
        return new PublicProductView(id, name, description, imageUrl, priceKobo, sellerStoreName,
                fees.buyerFee(), fees.total());
    }
}
