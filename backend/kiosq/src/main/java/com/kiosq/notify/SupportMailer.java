package com.kiosq.notify;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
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
import org.springframework.web.util.HtmlUtils;

/**
 * Emails a message typed on the contact page to the support inbox through Resend. Every typed value is escaped, so
 * nothing a visitor writes can inject markup. Fails with INTERNAL_ERROR when mail is not configured or Resend
 * refuses, so the visitor is told to write to the inbox directly instead of believing the message was sent.
 */
@Component
public class SupportMailer {

    private static final Logger log = LoggerFactory.getLogger(SupportMailer.class);
    private static final URI RESEND_URI = URI.create("https://api.resend.com/emails");

    private final ObjectMapper mapper;
    private final String apiKey;
    private final String from;
    private final String supportTo;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public SupportMailer(ObjectMapper mapper,
                         @Value("${kiosq.mail.resend-api-key:}") String apiKey,
                         @Value("${kiosq.mail.from:Kiosq <notifications@usekiosq.shop>}") String from,
                         @Value("${kiosq.mail.support-to:support@usekiosq.shop}") String supportTo) {
        this.mapper = mapper;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.from = from;
        this.supportTo = supportTo;
    }

    /** @param replyTo an email address to reply to, or null when the visitor gave a phone number */
    public void send(String name, String contact, String replyTo, String orderId, String message) {
        if (apiKey.isEmpty()) {
            log.warn("Support message not sent: RESEND_API_KEY is not set");
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }
        String who = name.isEmpty() ? contact : name;
        String html = "<div style=\"font-family:Arial,sans-serif;max-width:560px\">"
                + "<h3>New message from the Kiosq contact page</h3>"
                + "<p><b>Name:</b> " + (name.isEmpty() ? "(not given)" : esc(name)) + "<br>"
                + "<b>Contact:</b> " + esc(contact) + "<br>"
                + "<b>Order:</b> " + (orderId == null ? "(none)" : esc(orderId)) + "</p>"
                + "<p style=\"white-space:pre-wrap;border-left:3px solid #ccc;padding-left:12px\">"
                + esc(message) + "</p></div>";
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("from", from);
        body.put("to", List.of(supportTo));
        body.put("subject", "Kiosq support: " + oneLine(who, 60));
        body.put("html", html);
        if (replyTo != null) {
            body.put("reply_to", replyTo);
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(RESEND_URI)
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                log.warn("Resend rejected a support message: HTTP {}", response.statusCode());
                throw new ApiException(ErrorCode.INTERNAL_ERROR);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        } catch (IOException e) {
            log.warn("Support message could not be sent: {}", e.getClass().getSimpleName());
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }
    }

    private static String esc(String value) {
        return HtmlUtils.htmlEscape(value);
    }

    private static String oneLine(String value, int max) {
        String flat = value.replaceAll("[\\r\\n\\t]+", " ").trim();
        return flat.length() > max ? flat.substring(0, max) : flat;
    }
}
