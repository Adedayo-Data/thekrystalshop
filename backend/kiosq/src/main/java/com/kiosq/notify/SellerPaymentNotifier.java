package com.kiosq.notify;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

/**
 * Emails the seller when a buyer's payment is confirmed. It runs on its own thread after the payment is committed,
 * and it never throws, so a mail problem can never affect payment confirmation. Without {@code RESEND_API_KEY} it
 * only logs that nothing was sent. The email holds the product name, the seller's amount and a link to the order.
 * It holds no buyer details, PIN, token or payment reference.
 */
@Component
public class SellerPaymentNotifier {

    private static final Logger log = LoggerFactory.getLogger(SellerPaymentNotifier.class);
    private static final URI RESEND_URI = URI.create("https://api.resend.com/emails");

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final String apiKey;
    private final String from;
    private final String frontendOrigin;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public SellerPaymentNotifier(JdbcTemplate jdbc, ObjectMapper mapper,
                                 @Value("${kiosq.mail.resend-api-key:}") String apiKey,
                                 @Value("${kiosq.mail.from:Kiosq <notifications@usekiosq.shop>}") String from,
                                 @Value("${kiosq.security.frontend-origin:}") String frontendOrigin) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.from = from;
        this.frontendOrigin = frontendOrigin == null ? "" : frontendOrigin.trim().replaceAll("/+$", "");
    }

    /** Fire and forget. Safe to call right after the payment transaction commits. */
    public void notifyPaid(UUID orderId) {
        Thread.ofVirtual().name("seller-paid-mail").start(() -> {
            try {
                send(orderId);
            } catch (RuntimeException e) {
                log.warn("Seller payment email failed for order {}: {}", orderId, e.getClass().getSimpleName());
            }
        });
    }

    private void send(UUID orderId) {
        if (apiKey.isEmpty()) {
            log.info("Seller payment email skipped for order {}: RESEND_API_KEY is not set", orderId);
            return;
        }
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT s.email AS email, s.store_name AS store_name, p.name AS product_name,
                       (o.item_price_kobo - o.seller_fee_kobo) AS seller_kobo
                FROM orders o
                JOIN sellers s ON s.id = o.seller_id
                JOIN products p ON p.id = o.product_id
                WHERE o.id = ?
                """, orderId);
        if (rows.isEmpty()) {
            return;
        }
        Map<String, Object> row = rows.get(0);
        String email = (String) row.get("email");
        String product = HtmlUtils.htmlEscape((String) row.get("product_name"));
        String store = HtmlUtils.htmlEscape((String) row.get("store_name"));
        String amount = formatNaira(((Number) row.get("seller_kobo")).longValue());
        String link = frontendOrigin + "/app/orders/" + orderId;

        String html = "<div style=\"font-family:Arial,sans-serif;max-width:480px\">"
                + "<h2>You have a paid order, " + store + "</h2>"
                + "<p>A buyer has paid " + amount + " for <b>" + product + "</b>. The money is held safely in Kiosq escrow.</p>"
                + "<p><b>Next step:</b> deliver the item, then ask the buyer for their 4-digit PIN and enter it in your Kiosq app.</p>"
                + "<p><a href=\"" + link + "\" style=\"background:#0A0A0A;color:#fff;padding:12px 20px;"
                + "border-radius:999px;text-decoration:none;display:inline-block\">Open the order</a></p>"
                + "<p style=\"color:#555;font-size:12px\">Questions? Write to support@usekiosq.shop</p></div>";

        try {
            String body = mapper.writeValueAsString(Map.of(
                    "from", from,
                    "to", List.of(email),
                    "subject", "Paid order: " + amount + " is waiting in escrow",
                    "html", html));
            HttpRequest request = HttpRequest.newBuilder(RESEND_URI)
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                log.warn("Resend rejected the seller payment email for order {}: HTTP {}", orderId, response.statusCode());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.io.IOException e) {
            log.warn("Seller payment email could not be sent for order {}: {}", orderId, e.getClass().getSimpleName());
        }
    }

    static String formatNaira(long kobo) {
        long naira = kobo / 100;
        long rest = kobo % 100;
        String whole = String.format("%,d", naira);
        return rest == 0 ? "₦" + whole : "₦" + whole + "." + String.format("%02d", rest);
    }
}
