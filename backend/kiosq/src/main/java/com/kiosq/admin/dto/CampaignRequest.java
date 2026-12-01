package com.kiosq.admin.dto;

/** Subject and HTML for a seller email. Used for both the test send and the real send. */
public record CampaignRequest(String subject, String html) {
}
