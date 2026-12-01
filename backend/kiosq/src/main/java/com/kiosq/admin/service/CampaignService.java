package com.kiosq.admin.service;

import com.kiosq.admin.dto.AudienceView;
import com.kiosq.admin.dto.CampaignRequest;
import com.kiosq.admin.dto.CampaignView;
import com.kiosq.admin.dto.TestSendResponse;
import com.kiosq.audit.service.AuditService;
import com.kiosq.auth.AdminPrincipal;
import com.kiosq.common.Actor;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.notify.ResendClient;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Admin email to all sellers: audience count, test send, create a campaign, and the history list. */
@Service
public class CampaignService {

    static final int MAX_SUBJECT = 150;
    static final int MAX_HTML = 100_000;

    private final JdbcTemplate jdbc;
    private final ResendClient resend;
    private final AuditService audit;
    private final String supportEmail;

    public CampaignService(JdbcTemplate jdbc, ResendClient resend, AuditService audit,
                           @Value("${kiosq.mail.support-to:support@usekiosq.shop}") String supportEmail) {
        this.jdbc = jdbc;
        this.resend = resend;
        this.audit = audit;
        this.supportEmail = supportEmail;
    }

    @Transactional(readOnly = true)
    public AudienceView audience() {
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM sellers", Long.class);
        return new AudienceView(count == null ? 0 : count);
    }

    /** Sends the email to the signed-in admin only, so the admin sees exactly what sellers will get. */
    public TestSendResponse sendTest(AdminPrincipal admin, CampaignRequest request) {
        CampaignRequest valid = validate(request);
        requireMailConfigured();
        List<String> emails = jdbc.queryForList("SELECT email FROM admins WHERE id = ?", String.class, admin.id());
        if (emails.isEmpty()) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        String to = emails.get(0);
        ResendClient.Result result = resend.send(to,
                "[Test] " + CampaignEmailRenderer.subject(valid.subject(), "Your store", "Your name"),
                CampaignEmailRenderer.html(valid.html(), "Your store", "Your name", supportEmail),
                CampaignEmailRenderer.text(valid.html(), "Your store", "Your name"), null);
        if (!result.ok()) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "The test email was not sent (" + result.detail() + ").");
        }
        return new TestSendResponse(to);
    }

    /**
     * Saves the campaign and a snapshot of every seller as PENDING. The sender job (CampaignSendJob) does the
     * sending, so call {@code CampaignSendJob.kick()} after this returns.
     */
    @Transactional
    public CampaignView create(AdminPrincipal admin, CampaignRequest request) {
        CampaignRequest valid = validate(request);
        requireMailConfigured();
        Long running = jdbc.queryForObject("SELECT COUNT(*) FROM email_campaigns WHERE status = 'SENDING'", Long.class);
        if (running != null && running > 0) {
            throw new ApiException(ErrorCode.CONFLICT, "An email is still being sent. Wait for it to finish.");
        }
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO email_campaigns (id, subject, html_body, created_by) VALUES (?, ?, ?, ?)",
                id, valid.subject(), valid.html(), admin.id());
        int recipients = jdbc.update("""
                INSERT INTO email_campaign_recipients (campaign_id, seller_id, email, store_name, display_name)
                SELECT CAST(? AS uuid), s.id, s.email, s.store_name, s.display_name FROM sellers s ORDER BY s.created_at
                """, id);
        if (recipients == 0) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "There are no sellers to email yet.");
        }
        audit.record(null, "CAMPAIGN_CREATED", null, null, Actor.admin(admin.id()),
                Map.of("campaignId", id.toString(), "recipientCount", recipients));
        return get(id);
    }

    @Transactional(readOnly = true)
    public List<CampaignView> list() {
        return jdbc.query(SELECT_VIEW + " GROUP BY c.id ORDER BY c.created_at DESC LIMIT 50", (rs, i) -> view(rs));
    }

    private CampaignView get(UUID id) {
        return jdbc.query(SELECT_VIEW + " WHERE c.id = ? GROUP BY c.id", (rs, i) -> view(rs), id).get(0);
    }

    private static final String SELECT_VIEW = """
            SELECT c.id, c.subject, c.status, c.created_at, c.completed_at,
              COUNT(r.id) AS total,
              COUNT(r.id) FILTER (WHERE r.status = 'SENT') AS sent,
              COUNT(r.id) FILTER (WHERE r.status = 'FAILED') AS failed,
              COUNT(r.id) FILTER (WHERE r.status = 'PENDING') AS pending
            FROM email_campaigns c
            LEFT JOIN email_campaign_recipients r ON r.campaign_id = c.id
            """;

    private static CampaignView view(java.sql.ResultSet rs) throws java.sql.SQLException {
        java.sql.Timestamp completed = rs.getTimestamp("completed_at");
        return new CampaignView(rs.getObject("id", UUID.class), rs.getString("subject"), rs.getString("status"),
                rs.getLong("total"), rs.getLong("sent"), rs.getLong("failed"), rs.getLong("pending"),
                rs.getTimestamp("created_at").toInstant(), completed == null ? null : completed.toInstant());
    }

    private void requireMailConfigured() {
        if (!resend.isConfigured()) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "Email is not set up on the server (RESEND_API_KEY).");
        }
    }

    static CampaignRequest validate(CampaignRequest request) {
        String subject = request == null || request.subject() == null ? "" : request.subject().trim();
        String html = request == null || request.html() == null ? "" : request.html().trim();
        if (subject.isEmpty() || subject.length() > MAX_SUBJECT) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "The subject must be 1 to " + MAX_SUBJECT + " characters.");
        }
        if (subject.contains("\n") || subject.contains("\r")) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "The subject must be on one line.");
        }
        if (html.isEmpty() || html.length() > MAX_HTML) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "The email HTML must be 1 to " + MAX_HTML + " characters.");
        }
        if (html.toLowerCase(Locale.ROOT).contains("<script")) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR,
                    "Remove the <script> tags. Email apps do not run scripts and spam filters dislike them.");
        }
        return new CampaignRequest(subject, html);
    }
}
