package com.kiosq.product.dto;

import java.util.List;

/**
 * A seller's public page: store name and active products. It has no floor price, seller email, phone or bank
 * details, by design.
 */
public record StorefrontView(String storeName, String storeSlug, List<PublicProductView> products) {
}
