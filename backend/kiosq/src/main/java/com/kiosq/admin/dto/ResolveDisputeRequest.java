package com.kiosq.admin.dto;

/** Body of dispute resolution. The decision is REFUND or RELEASE; the reference is needed for REFUND only. */
public record ResolveDisputeRequest(String decision, String refundTransferReference) {
}
