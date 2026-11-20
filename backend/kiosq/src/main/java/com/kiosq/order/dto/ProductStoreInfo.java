package com.kiosq.order.dto;

/** The product and store details added to the buyer order view. Any component may be null. */
public record ProductStoreInfo(String productName, String productImageUrl, String sellerStoreName) {}
