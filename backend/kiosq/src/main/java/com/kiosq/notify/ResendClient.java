package com.kiosq.notify;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Sends one campaign email through Resend and reports the outcome. Never throws for a delivery problem, and never logs the
 * API key, the recipient address or the message body.
 */
@Component
public class ResendClient {

    private static final Logger log = LoggerFactory.getLogger(ResendClient.class);
    private static final URI RESEND_URI = URI.create("https://api.resend.com/emails");

    /**
     * @param ok        Resend accepted the email
     * @param retryable true when trying again later may work (network error, HTTP 429 or 5xx)
     * @param detail    short, safe description for the admin list, for example "HTTP 422"
     */
    public record Result(boolean ok, boolean retryable, String detail) {
        static Result accepted() {
            return new Result(true, false, null);
        }
    }

    private final ObjectMapper mapper;
    private final String apiKey;
    private final String from;
    private final String mailFrom;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public ResendClient(ObjectMapper mapper,
                        @Value("${kiosq.mail.resend-api-key:}") String apiKey,
                        @Value("${kiosq.mail.from:Kiosq <notifications@usekiosq.shop>}") String from,
                        @Value("${kiosq.mail.campaign-from:}") String campaignFrom) {
        this.mapper = mapper;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        // Campaign emails come from CAMPAIGN_MAIL_FROM. Replies go to that address. MAIL_FROM is the fallback.
        this.mailFrom = from;
        this.from = campaignFrom == null || campaignFrom.isBlank() ? from : campaignFrom.trim();
    }

    public boolean isConfigured() {
        return !apiKey.isEmpty();
    }

    /**
     * Sends a system email (for example a sign-in code) from MAIL_FROM, not from the campaign sender whose replies
     * go to a person.
     */
    public Result sendTransactional(String to, String subject, String html, String text) {
        return post(mailFrom, to, subject, html, text, null);
    }

    /** @param idempotencyKey optional. Resend ignores a repeat of the same key, so a retry never double-sends. */
    public Result send(String to, String subject, String html, String text, String idempotencyKey) {
        return post(from, to, subject, html, text, idempotencyKey);
    }

    private Result post(String sender, String to, String subject, String html, String text, String idempotencyKey) {
        if (!isConfigured()) {
            return new Result(false, false, "Email is not set up");
        }
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("from", sender);
            body.put("to", List.of(to));
            body.put("subject", subject);
            body.put("html", html);
            body.put("text", text);
            HttpRequest.Builder request = HttpRequest.newBuilder(RESEND_URI)
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body), StandardCharsets.UTF_8));
            if (idempotencyKey != null) {
                request.header("Idempotency-Key", idempotencyKey);
            }
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status / 100 == 2) {
                return Result.accepted();
            }
            log.warn("Resend rejected an email: HTTP {}", status);
            return new Result(false, status == 429 || status >= 500, "HTTP " + status);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(false, true, "Interrupted");
        } catch (IOException e) {
            log.warn("Email could not be sent: {}", e.getClass().getSimpleName());
            return new Result(false, true, "Network error");
        }
    }
}
