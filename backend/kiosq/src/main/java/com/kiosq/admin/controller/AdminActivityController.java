package com.kiosq.admin.controller;

import com.kiosq.admin.dto.ActivityRow;
import com.kiosq.admin.service.AdminActivityService;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/activity")
public class AdminActivityController {

    private final AdminActivityService activity;

    public AdminActivityController(AdminActivityService activity) {
        this.activity = activity;
    }

    @GetMapping
    public List<ActivityRow> list() {
        return activity.list();
    }
}
