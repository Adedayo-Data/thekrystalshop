package com.kiosq.order.dto;

import java.util.List;

/** Buyer's issue report. Values are validated by BuyerActionService. */
public record ReportIssueRequest(String reason, String note, List<String> photoUrls) {
}
