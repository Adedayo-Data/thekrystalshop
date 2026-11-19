package com.kiosq.product.service;

import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.product.dto.PublicProductView;
import com.kiosq.product.entity.Product;
import com.kiosq.product.repository.ProductRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductService {

    private final ProductRepository repository;

    public ProductService(ProductRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public PublicProductView getPublic(String rawId) {
        UUID id;
        try {
            id = UUID.fromString(rawId);
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.PRODUCT_NOT_FOUND);
        }
        Product p = repository.findByIdAndActiveTrue(id)
                .orElseThrow(() -> new ApiException(ErrorCode.PRODUCT_NOT_FOUND));
        return new PublicProductView(p.getId(), p.getName(), p.getDescription(), p.getImageUrl(),
                p.getAskingPriceKobo());
    }
}
