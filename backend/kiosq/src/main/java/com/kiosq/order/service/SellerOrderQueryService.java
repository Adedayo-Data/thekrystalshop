package com.kiosq.order.service;

import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.order.dto.SellerOrderDetail;
import com.kiosq.order.dto.SellerOrderSummary;
import com.kiosq.order.repository.SellerOrderQueryRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SellerOrderQueryService {

    static final int LIST_LIMIT = 100;

    private final SellerOrderQueryRepository repository;

    public SellerOrderQueryService(SellerOrderQueryRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public List<SellerOrderSummary> list(UUID sellerId) {
        return repository.findVisible(sellerId, LIST_LIMIT);
    }

    /** Malformed, missing, other seller's and unpaid orders all give the same NOT_FOUND. */
    @Transactional(readOnly = true)
    public SellerOrderDetail detail(UUID sellerId, String rawOrderId) {
        UUID orderId;
        try {
            orderId = UUID.fromString(rawOrderId);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw notFound();
        }
        return repository.findVisibleOne(sellerId, orderId).orElseThrow(SellerOrderQueryService::notFound);
    }

    private static ApiException notFound() {
        return new ApiException(ErrorCode.NOT_FOUND);
    }
}
