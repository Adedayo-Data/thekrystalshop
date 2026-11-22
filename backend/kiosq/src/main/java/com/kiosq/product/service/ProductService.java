package com.kiosq.product.service;

import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.common.FeeProperties;
import com.kiosq.product.dto.PublicProductView;
import com.kiosq.product.repository.ProductRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductService {

    private final ProductRepository repository;
    private final FeeProperties fees;

    public ProductService(ProductRepository repository, FeeProperties fees) {
        this.repository = repository;
        this.fees = fees;
    }

    @Transactional(readOnly = true)
    public PublicProductView getPublic(String rawId) {
        UUID id;
        try {
            id = UUID.fromString(rawId);
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.PRODUCT_NOT_FOUND);
        }
        return repository.findPublicById(id)
                .map(view -> view.withFees(fees.toFeeConfig()))
                .orElseThrow(() -> new ApiException(ErrorCode.PRODUCT_NOT_FOUND));
    }
}
