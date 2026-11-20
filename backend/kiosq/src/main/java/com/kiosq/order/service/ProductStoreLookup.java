package com.kiosq.order.service;

import com.kiosq.order.dto.ProductStoreInfo;
import java.util.Optional;
import java.util.UUID;

/** Finds the current product name, image and store name for an order's product. */
public interface ProductStoreLookup {

    Optional<ProductStoreInfo> find(UUID productId);
}
