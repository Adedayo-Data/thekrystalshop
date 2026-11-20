package com.kiosq.product.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.product.dto.ValidatedProduct;

/** Pure validation of a product JSON object. The first failing field wins. */
public final class ProductInputValidator {

    static final int NAME_MAX = 150;
    static final int DESCRIPTION_MAX = 2000;
    static final int IMAGE_URL_MAX = 2048;

    private final long maxOrderKobo;
    private final CloudinaryImageUrlValidator urls;

    public ProductInputValidator(long maxOrderKobo, CloudinaryImageUrlValidator urls) {
        this.maxOrderKobo = maxOrderKobo;
        this.urls = urls;
    }

    /**
     * @param pathPrefix "" for a single product, "products[3]." for a batch item
     * @param allowActive true on update, false on create (where {@code active} is ignored)
     */
    public ValidatedProduct validate(JsonNode item, String pathPrefix, boolean allowActive) {
        String p = pathPrefix == null ? "" : pathPrefix;
        if (item == null || !item.isObject()) {
            throw fail(p, "", "must be a JSON object");
        }

        // name
        JsonNode nameNode = item.get("name");
        if (nameNode == null || !nameNode.isTextual()) {
            throw fail(p, "name", "is required and must be text");
        }
        String name = nameNode.asText().strip();
        int nameLen = name.codePointCount(0, name.length());
        if (nameLen < 1 || nameLen > NAME_MAX) {
            throw fail(p, "name", "must be 1 to " + NAME_MAX + " characters");
        }

        // description
        String description = "";
        JsonNode descNode = item.get("description");
        if (descNode != null && !descNode.isNull()) {
            if (!descNode.isTextual()) {
                throw fail(p, "description", "must be text");
            }
            description = descNode.asText();
            if (description.codePointCount(0, description.length()) > DESCRIPTION_MAX) {
                throw fail(p, "description", "must be at most " + DESCRIPTION_MAX + " characters");
            }
        }

        // imageUrl
        JsonNode imageNode = item.get("imageUrl");
        if (imageNode == null || !imageNode.isTextual()) {
            throw fail(p, "imageUrl", "is required and must be text");
        }
        String imageUrl = imageNode.asText();
        if (imageUrl.length() > IMAGE_URL_MAX || !urls.isValid(imageUrl)) {
            throw fail(p, "imageUrl", "must be an image uploaded through Kiosq");
        }

        // askingPriceKobo
        Long asking = readKobo(item.get("askingPriceKobo"));
        if (asking == null || asking <= 0 || asking > maxOrderKobo) {
            throw fail(p, "askingPriceKobo",
                    "must be a whole number of kobo between 1 and " + maxOrderKobo);
        }

        // floorPriceKobo
        long floor = asking;
        JsonNode floorNode = item.get("floorPriceKobo");
        if (floorNode != null && !floorNode.isNull()) {
            Long f = readKobo(floorNode);
            if (f == null || f <= 0 || f > asking) {
                throw fail(p, "floorPriceKobo",
                        "must be a whole number of kobo between 1 and the asking price");
            }
            floor = f;
        }

        // active
        Boolean active = null;
        if (allowActive) {
            JsonNode activeNode = item.get("active");
            if (activeNode != null && !activeNode.isNull()) {
                if (!activeNode.isBoolean()) {
                    throw fail(p, "active", "must be true or false");
                }
                active = activeNode.booleanValue();
            }
        }

        return new ValidatedProduct(name, description, imageUrl, asking, floor, active);
    }

    /** Returns the value only for a JSON integer that fits a long. Strings, decimals and exponents give null. */
    private static Long readKobo(JsonNode node) {
        if (node == null || !node.isIntegralNumber() || !node.canConvertToLong()) {
            return null;
        }
        return node.longValue();
    }

    private static ApiException fail(String prefix, String field, String reason) {
        String text = field.isEmpty() ? reason : field + " " + reason;
        return new ApiException(ErrorCode.VALIDATION_ERROR, prefix + text);
    }
}
