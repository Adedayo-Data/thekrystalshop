package com.kiosq.auth.dto;

import java.time.Instant;

/** The short pass sent back in the {@code X-Step-Up-Token} header on a sensitive change. */
public record StepUpResponse(String stepUpToken, Instant expiresAt) {
}
