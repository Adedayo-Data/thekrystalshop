package com.kiosq.admin.controller;

import com.kiosq.admin.dto.SourceRow;
import com.kiosq.admin.service.AdminSourcesService;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/sources")
public class AdminSourcesController {

    private final AdminSourcesService sources;

    public AdminSourcesController(AdminSourcesService sources) {
        this.sources = sources;
    }

    @GetMapping
    public List<SourceRow> list() {
        return sources.list();
    }
}
