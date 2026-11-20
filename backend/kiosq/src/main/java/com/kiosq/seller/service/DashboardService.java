package com.kiosq.seller.service;

import com.kiosq.seller.dto.DashboardSummary;
import com.kiosq.seller.repository.DashboardQueryRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DashboardService {

    private final DashboardQueryRepository repository;

    public DashboardService(DashboardQueryRepository repository) {
        this.repository = repository;
    }

    /** The seller id must come from the JWT principal only. */
    @Transactional(readOnly = true)
    public DashboardSummary summary(UUID sellerId) {
        return repository.summarize(sellerId);
    }
}
