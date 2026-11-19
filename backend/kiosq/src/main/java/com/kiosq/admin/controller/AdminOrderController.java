package com.kiosq.admin.controller;

import com.kiosq.admin.service.AdminOrderService;
import com.kiosq.auth.AdminPrincipal;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/orders")
public class AdminOrderController {

    private final AdminOrderService service;

    public AdminOrderController(AdminOrderService service) {
        this.service = service;
    }

    @PostMapping("/{id}/unlock-pin")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unlockPin(@AuthenticationPrincipal AdminPrincipal admin, @PathVariable UUID id) {
        service.unlockPin(admin, id);
    }
}
