package com.kiosq.admin.controller;

import com.kiosq.admin.dto.DisputeView;
import com.kiosq.admin.dto.ResolveDisputeRequest;
import com.kiosq.admin.service.DisputeAdminService;
import com.kiosq.auth.AdminPrincipal;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/disputes")
public class AdminDisputeController {

    private final DisputeAdminService disputes;

    public AdminDisputeController(DisputeAdminService disputes) {
        this.disputes = disputes;
    }

    @GetMapping
    public List<DisputeView> list(@RequestParam(required = false) String status) {
        return disputes.list(status);
    }

    @PostMapping("/{id}/resolve")
    public DisputeView resolve(@AuthenticationPrincipal AdminPrincipal admin,
                               @PathVariable UUID id,
                               @RequestBody ResolveDisputeRequest request) {
        return disputes.resolve(admin, id, request.decision(), request.refundTransferReference());
    }
}
