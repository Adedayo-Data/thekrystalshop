package com.kiosq.admin.controller;

import com.kiosq.admin.dto.AudienceView;
import com.kiosq.admin.dto.CampaignRequest;
import com.kiosq.admin.dto.CampaignView;
import com.kiosq.admin.dto.TestSendResponse;
import com.kiosq.admin.service.CampaignSendJob;
import com.kiosq.admin.service.CampaignService;
import com.kiosq.auth.AdminPrincipal;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/campaigns")
public class AdminCampaignController {

    private final CampaignService campaigns;
    private final CampaignSendJob sender;

    public AdminCampaignController(CampaignService campaigns, CampaignSendJob sender) {
        this.campaigns = campaigns;
        this.sender = sender;
    }

    @GetMapping
    public List<CampaignView> list() {
        return campaigns.list();
    }

    @GetMapping("/audience")
    public AudienceView audience() {
        return campaigns.audience();
    }

    @PostMapping("/test")
    public TestSendResponse test(@AuthenticationPrincipal AdminPrincipal admin, @RequestBody CampaignRequest request) {
        return campaigns.sendTest(admin, request);
    }

    @PostMapping
    public CampaignView create(@AuthenticationPrincipal AdminPrincipal admin, @RequestBody CampaignRequest request) {
        CampaignView created = campaigns.create(admin, request);
        sender.kick();
        return created;
    }
}
