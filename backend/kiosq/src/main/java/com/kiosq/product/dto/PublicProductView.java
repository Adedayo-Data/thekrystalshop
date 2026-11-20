package com.kiosq.product.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;

/**
 * What a buyer may see. It has no floor price field, by design. {@code sellerStoreName} is omitted when null;
 * {@code description} is still written as null.
 */
public record PublicProductView(UUID id, String name, String description, String imageUrl, long priceKobo,
                                @JsonInclude(JsonInclude.Include.NON_NULL) String sellerStoreName) {

    public PublicProductView(UUID id, String name, String description, String imageUrl, long priceKobo) {
        this(id, name, description, imageUrl, priceKobo, null);
    }
}
