package com.kiosq.admin.controller;

import com.kiosq.admin.dto.MarkPaidRequest;
import com.kiosq.admin.dto.MarkPaidResponse;
import com.kiosq.admin.dto.PayoutQueueItem;
import com.kiosq.admin.service.PayoutService;
import com.kiosq.auth.AdminPrincipal;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/payouts")
public class AdminPayoutController {

    private final PayoutService payouts;

    public AdminPayoutController(PayoutService payouts) {
        this.payouts = payouts;
    }

    @GetMapping
    public List<PayoutQueueItem> queue() {
        return payouts.queue();
    }

    @PostMapping("/{orderId}/mark-paid")
    public MarkPaidResponse markPaid(@AuthenticationPrincipal AdminPrincipal admin,
                                     @PathVariable UUID orderId,
                                     @RequestBody MarkPaidRequest request) {
        return payouts.markPaid(admin, orderId, request.transferReference());
    }
}
