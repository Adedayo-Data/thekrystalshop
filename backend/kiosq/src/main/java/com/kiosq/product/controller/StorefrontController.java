package com.kiosq.product.controller;

import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.common.FeeProperties;
import com.kiosq.product.dto.PublicProductView;
import com.kiosq.product.dto.StorefrontView;
import com.kiosq.product.repository.ProductRepository;
import com.kiosq.seller.repository.SellerRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public seller page by seller id. No login. Shows only active products and never the floor price. */
@RestController
@RequestMapping("/api/v1/stores")
public class StorefrontController {

    private final ProductRepository products;
    private final SellerRepository sellers;
    private final FeeProperties fees;

    public StorefrontController(ProductRepository products, SellerRepository sellers, FeeProperties fees) {
        this.products = products;
        this.sellers = sellers;
        this.fees = fees;
    }

    /** The reference is a store slug, or a seller id so links shared before slugs existed keep working. */
    @GetMapping("/{ref}")
    @Transactional(readOnly = true)
    public StorefrontView get(@PathVariable("ref") String ref) {
        var seller = findSeller(ref).orElseThrow(() -> new ApiException(ErrorCode.PRODUCT_NOT_FOUND));
        UUID id = seller.getId();
        List<PublicProductView> items = products.findBySellerIdAndActiveTrueOrderByCreatedAtDescIdDesc(id).stream()
                .map(p -> new PublicProductView(p.getId(), p.getName(), p.getDescription(), p.getImageUrl(),
                        p.getAskingPriceKobo(), seller.getStoreName()).withFees(fees.toFeeConfig()))
                .toList();
        return new StorefrontView(seller.getStoreName(), seller.getStoreSlug(), items);
    }

    private java.util.Optional<com.kiosq.seller.entity.Seller> findSeller(String ref) {
        try {
            return sellers.findById(UUID.fromString(ref));
        } catch (IllegalArgumentException notAnId) {
            return sellers.findByStoreSlugLower(ref.toLowerCase(java.util.Locale.ROOT));
        }
    }
}
