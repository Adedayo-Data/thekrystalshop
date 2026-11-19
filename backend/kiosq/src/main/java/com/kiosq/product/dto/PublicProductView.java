package com.kiosq.product.dto;

import java.util.UUID;

/** What a buyer may see. It has no floor price field, by design. */
public record PublicProductView(UUID id, String name, String description, String imageUrl, long priceKobo) {
}
