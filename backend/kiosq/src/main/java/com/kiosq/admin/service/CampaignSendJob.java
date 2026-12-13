package com.kiosq.admin.service;

import com.kiosq.notify.ResendClient;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Sends the PENDING recipients of every SENDING campaign. It runs right after a campaign is created, on every
 * startup and every 5 minutes, so a restart or a sleeping free-tier server never leaves a campaign half sent.
 * Each email carries a Resend idempotency key, so a retry after a crash cannot deliver the same email twice.
 */
@Component
public class CampaignSendJob {

    private static final Logger log = LoggerFactory.getLogger(CampaignSendJob.class);
    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    /**
     * True when a campaign may be waiting to send: set at startup, when an admin starts a campaign (kick), and while
     * a campaign is still SENDING after a pass. The 5-minute check skips the database when it is false, so a
     * scale-to-zero database can sleep.
     */
    private final AtomicBoolean mayHaveWork = new AtomicBoolean(true);
    private static final int MAX_ATTEMPTS = 3;
    /** Resend allows 2 requests per second by default. */
    private static final long PAUSE_MS = 600;

    private final JdbcTemplate jdbc;
    private final ResendClient resend;
    private final String supportEmail;

    public CampaignSendJob(JdbcTemplate jdbc, ResendClient resend,
                           @Value("${kiosq.mail.support-to:support@usekiosq.shop}") String supportEmail) {
        this.jdbc = jdbc;
        this.resend = resend;
        this.supportEmail = supportEmail;
    }

    /** Starts a run in the background and returns at once. */
    public void kick() {
        mayHaveWork.set(true);
        Thread.ofVirtual().name("campaign-send").start(() -> run("kick"));
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        kick();
    }

    @Scheduled(fixedDelay = 300_000, initialDelay = 300_000)
    public void every5Minutes() {
        if (!mayHaveWork.get()) {
            return; // nothing can be waiting, so leave the database alone
        }
        run("scheduled");
    }

    void run(String trigger) {
        if (!RUNNING.compareAndSet(false, true)) {
            return;
        }
        try {
            // Cleared before reading. A kick that arrives during this pass sets it again, so its campaign is
            // picked up by the next 5-minute check.
            mayHaveWork.set(false);
            if (!resend.isConfigured()) {
                return;
            }
            List<Map<String, Object>> campaigns = jdbc.queryForList(
                    "SELECT id, subject, html_body FROM email_campaigns WHERE status = 'SENDING' ORDER BY created_at");
            for (Map<String, Object> c : campaigns) {
                sendCampaign((UUID) c.get("id"), (String) c.get("subject"), (String) c.get("html_body"));
            }
            if (!campaigns.isEmpty()) {
                Integer stillSending = jdbc.queryForObject(
                        "SELECT count(*) FROM email_campaigns WHERE status = 'SENDING'", Integer.class);
                if (stillSending != null && stillSending > 0) {
                    mayHaveWork.set(true);
                }
            }
        } catch (Exception e) {
            mayHaveWork.set(true);
            log.error("Campaign job failed on {} run; will retry on next run", trigger, e);
        } finally {
            RUNNING.set(false);
        }
    }

    private void sendCampaign(UUID campaignId, String subject, String html) throws InterruptedException {
        List<Map<String, Object>> pending = jdbc.queryForList("""
                SELECT id, seller_id, email, store_name, display_name, attempts FROM email_campaign_recipients
                WHERE campaign_id = ? AND status = 'PENDING' ORDER BY id
                """, campaignId);
        for (Map<String, Object> r : pending) {
            long rowId = ((Number) r.get("id")).longValue();
            int attempts = ((Number) r.get("attempts")).intValue() + 1;
            String store = (String) r.get("store_name");
            String firstName = CampaignEmailRenderer.firstName((String) r.get("display_name"));
            ResendClient.Result result = resend.send((String) r.get("email"),
                    CampaignEmailRenderer.subject(subject, store, firstName),
                    CampaignEmailRenderer.html(html, store, firstName, supportEmail),
                    CampaignEmailRenderer.text(html, store, firstName),
                    "campaign-" + campaignId + "-" + r.get("seller_id"));
            if (result.ok()) {
                jdbc.update("UPDATE email_campaign_recipients SET status = 'SENT', attempts = ?, error = NULL, "
                        + "sent_at = now() WHERE id = ?", attempts, rowId);
            } else if (result.retryable() && attempts < MAX_ATTEMPTS) {
                jdbc.update("UPDATE email_campaign_recipients SET attempts = ?, error = ? WHERE id = ?",
                        attempts, result.detail(), rowId);
            } else {
                jdbc.update("UPDATE email_campaign_recipients SET status = 'FAILED', attempts = ?, error = ? "
                        + "WHERE id = ?", attempts, result.detail(), rowId);
            }
            Thread.sleep(PAUSE_MS);
        }
        Long stillPending = jdbc.queryForObject(
                "SELECT COUNT(*) FROM email_campaign_recipients WHERE campaign_id = ? AND status = 'PENDING'",
                Long.class, campaignId);
        if (stillPending != null && stillPending == 0) {
            jdbc.update("UPDATE email_campaigns SET status = 'COMPLETED', completed_at = now() WHERE id = ?",
                    campaignId);
        }
    }
}
