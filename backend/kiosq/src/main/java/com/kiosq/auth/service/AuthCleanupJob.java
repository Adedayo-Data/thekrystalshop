package com.kiosq.auth.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes login codes and refresh tokens that can no longer matter. Runs on startup (catch-up after a restart) and
 * every hour. A failure is logged and never stops the schedule. Scheduling is switched on in ReleaseScheduler.
 */
@Component
public class AuthCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(AuthCleanupJob.class);

    private final LoginCodeService codes;
    private final RefreshTokenService refreshTokens;

    public AuthCleanupJob(LoginCodeService codes, RefreshTokenService refreshTokens) {
        this.codes = codes;
        this.refreshTokens = refreshTokens;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        runOnce();
    }

    @Scheduled(fixedDelay = 3_600_000, initialDelay = 3_600_000)
    public void hourly() {
        runOnce();
    }

    void runOnce() {
        try {
            int removedCodes = codes.deleteStale();
            int removedTokens = refreshTokens.deleteStale();
            if (removedCodes > 0 || removedTokens > 0) {
                log.info("Auth cleanup removed {} login codes and {} refresh tokens", removedCodes, removedTokens);
            }
        } catch (RuntimeException e) {
            log.error("Auth cleanup failed; will retry on the next run", e);
        }
    }
}
