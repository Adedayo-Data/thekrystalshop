package com.kiosq.product.dto;

/** Product input after validation. {@code active} is null when the request did not supply it. */
public record ValidatedProduct(String name, String description, String imageUrl,
                               long askingPriceKobo, long floorPriceKobo, Boolean active) {}
