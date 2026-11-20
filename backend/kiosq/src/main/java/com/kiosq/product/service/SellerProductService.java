package com.kiosq.product.service;

import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.product.dto.SellerProductView;
import com.kiosq.product.dto.ValidatedProduct;
import com.kiosq.product.entity.Product;
import com.kiosq.product.repository.ProductRepository;
import com.kiosq.seller.repository.SellerRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

/** Seller-side product writes and reads. There is no delete: a product is hidden with active=false. */
@Service
public class SellerProductService {

    static final int PRODUCT_CAP = 20;

    private final ProductRepository products;
    private final SellerRepository sellers;
    private final Clock clock;

    public SellerProductService(ProductRepository products, SellerRepository sellers, Clock clock) {
        this.products = products;
        this.sellers = sellers;
        this.clock = clock;
    }

    /** Creates all items or none. The seller row lock serialises concurrent creates for one seller. */
    @Transactional
    public List<SellerProductView> createAll(UUID sellerId, List<ValidatedProduct> items) {
        sellers.findByIdForUpdate(sellerId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        long existing = products.countBySellerId(sellerId);
        if (existing + items.size() > PRODUCT_CAP) {
            throw new ApiException(ErrorCode.PRODUCT_LIMIT_EXCEEDED,
                    "You can have at most " + PRODUCT_CAP + " products. You have " + existing + ".");
        }
        Instant base = clock.instant();
        List<Product> rows = IntStream.range(0, items.size()).mapToObj(i -> {
            ValidatedProduct v = items.get(i);
            return new Product(UUID.randomUUID(), sellerId, v.name(), v.description(), v.imageUrl(),
                    v.askingPriceKobo(), v.floorPriceKobo(), base.plus(i, ChronoUnit.MICROS));
        }).toList();
        return products.saveAll(rows).stream().map(SellerProductView::from).toList();
    }

    @Transactional
    public SellerProductView update(UUID sellerId, String rawId, ValidatedProduct v) {
        UUID id = parseId(rawId);
        Product p = products.findByIdAndSellerId(id, sellerId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        p.setName(v.name());
        p.setDescription(v.description());
        p.setImageUrl(v.imageUrl());
        p.setAskingPriceKobo(v.askingPriceKobo());
        p.setFloorPriceKobo(v.floorPriceKobo());
        if (v.active() != null) {
            p.setActive(v.active());
        }
        return SellerProductView.from(products.saveAndFlush(p));
    }

    @Transactional(readOnly = true)
    public List<SellerProductView> list(UUID sellerId) {
        return products.findBySellerIdOrderByCreatedAtDescIdDesc(sellerId).stream()
                .map(SellerProductView::from).toList();
    }

    private static UUID parseId(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
    }
}
