package com.kiosq.product.dto;

import com.kiosq.product.entity.Product;

import java.time.Instant;
import java.util.UUID;

/** What a seller sees of their own product. It carries the floor price, so it is never public. */
public record SellerProductView(UUID id, String name, String description, String imageUrl,
                                long askingPriceKobo, long floorPriceKobo, boolean active,
                                Instant createdAt) {

    public static SellerProductView from(Product p) {
        return new SellerProductView(p.getId(), p.getName(), p.getDescription(), p.getImageUrl(),
                p.getAskingPriceKobo(), p.getFloorPriceKobo(), p.isActive(), p.getCreatedAt());
    }
}
