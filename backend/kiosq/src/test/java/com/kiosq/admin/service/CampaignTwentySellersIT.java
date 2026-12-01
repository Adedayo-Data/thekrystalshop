package com.kiosq.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.kiosq.admin.dto.CampaignRequest;
import com.kiosq.admin.dto.CampaignView;
import com.kiosq.auth.AdminPrincipal;
import com.kiosq.notify.ResendClient;
import com.kiosq.support.AbstractPostgresIT;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Checks that an admin email to 20 sellers is saved, sent to each seller once, and finished, using real
 * PostgreSQL and a fake Resend. Nothing is sent to the internet.
 *
 * <p>Requires Docker (Testcontainers).
 */
class CampaignTwentySellersIT extends AbstractPostgresIT {

    private static final int SELLERS = 20;

    @MockitoBean
    private ResendClient resend;

    @Autowired
    private CampaignService service;

    @Autowired
    private CampaignSendJob job;

    private JdbcTemplate jdbc;
    private AdminPrincipal admin;
    private final List<Sent> sent = new CopyOnWriteArrayList<>();

    private record Sent(String to, String subject, String html, String key) {
    }

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(dataSource);
        UUID adminId = UUID.randomUUID();
        jdbc.update("INSERT INTO admins (id, email, password_hash) VALUES (?, ?, 'h')", adminId, "admin@example.com");
        admin = new AdminPrincipal(adminId);
        for (int i = 1; i <= SELLERS; i++) {
            jdbc.update("INSERT INTO sellers (id, email, password_hash, display_name, store_name) "
                    + "VALUES (?, ?, 'h', ?, ?)", UUID.randomUUID(), "seller" + i + "@example.com", "Ada" + i + " Obi",
                    "Store " + i);
        }
        when(resend.isConfigured()).thenReturn(true);
    }

    private CampaignRequest request() {
        return new CampaignRequest("Happy New Month, {{name}}!", "<p>Hi {{name}}, welcome {{storeName}}.</p>");
    }

    @Test
    void twentySellersAllGetTheEmailExactlyOnce() {
        when(resend.send(anyString(), anyString(), anyString(), anyString(), anyString())).thenAnswer(inv -> {
            sent.add(new Sent(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2), inv.getArgument(4)));
            return new ResendClient.Result(true, false, null);
        });

        CampaignView created = service.create(admin, request());
        assertThat(created.recipientCount()).isEqualTo(SELLERS);
        assertThat(created.status()).isEqualTo("SENDING");

        long start = System.nanoTime();
        job.run("test");
        long seconds = (System.nanoTime() - start) / 1_000_000_000L;
        System.out.println("20-seller send finished in " + seconds + "s (fake Resend, 600 ms pause per email)");

        assertThat(sent).hasSize(SELLERS);
        assertThat(sent.stream().map(Sent::to).collect(java.util.stream.Collectors.toSet())).hasSize(SELLERS);
        assertThat(sent.stream().map(Sent::key).collect(java.util.stream.Collectors.toSet())).hasSize(SELLERS);
        assertThat(sent).allSatisfy(s -> assertThat(s.html()).doesNotContain("{{storeName}}").contains("Store ").contains("Hi Ada"));
        assertThat(sent).allSatisfy(s -> assertThat(s.subject()).matches("Happy New Month, Ada\\d+!"));

        CampaignView done = service.list().get(0);
        assertThat(done.status()).isEqualTo("COMPLETED");
        assertThat(done.sentCount()).isEqualTo(SELLERS);
        assertThat(done.failedCount()).isZero();
        assertThat(done.pendingCount()).isZero();

        // A second run must not email anyone again.
        job.run("test-again");
        assertThat(sent).hasSize(SELLERS);
    }

    @Test
    void temporaryErrorsAreRetriedAndPermanentErrorsDoNotStopTheRest() {
        java.util.concurrent.atomic.AtomicBoolean rateLimitedOnce = new java.util.concurrent.atomic.AtomicBoolean();
        when(resend.send(anyString(), anyString(), anyString(), anyString(), anyString())).thenAnswer(inv -> {
            String to = inv.getArgument(0);
            if (to.equals("seller1@example.com")) {
                return new ResendClient.Result(false, false, "HTTP 422"); // bad address: fail for good
            }
            if (to.equals("seller2@example.com") && rateLimitedOnce.compareAndSet(false, true)) {
                return new ResendClient.Result(false, true, "HTTP 429"); // rate limited: try again later
            }
            sent.add(new Sent(to, inv.getArgument(1), inv.getArgument(2), inv.getArgument(4)));
            return new ResendClient.Result(true, false, null);
        });

        service.create(admin, request());
        job.run("first");
        CampaignView afterFirst = service.list().get(0);
        assertThat(afterFirst.sentCount()).isEqualTo(SELLERS - 2);
        assertThat(afterFirst.failedCount()).isEqualTo(1);
        assertThat(afterFirst.pendingCount()).isEqualTo(1);
        assertThat(afterFirst.status()).isEqualTo("SENDING");

        job.run("second"); // the 5-minute run picks up the waiting seller
        CampaignView afterSecond = service.list().get(0);
        assertThat(afterSecond.sentCount()).isEqualTo(SELLERS - 1);
        assertThat(afterSecond.failedCount()).isEqualTo(1);
        assertThat(afterSecond.pendingCount()).isZero();
        assertThat(afterSecond.status()).isEqualTo("COMPLETED");
    }

    @Test
    void secondCampaignIsRefusedWhileOneIsSending() {
        service.create(admin, request());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.create(admin, request()))
                .hasMessageContaining("still being sent");
    }

    @Test
    void auditRowIsWrittenWithoutAnOrder() {
        service.create(admin, request());
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT action, actor_type, order_id FROM audit_entries WHERE action = 'CAMPAIGN_CREATED'");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("actor_type")).isEqualTo("ADMIN");
        assertThat(rows.get(0).get("order_id")).isNull();
    }
}
