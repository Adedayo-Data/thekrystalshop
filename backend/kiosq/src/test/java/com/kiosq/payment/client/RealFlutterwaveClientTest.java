package com.kiosq.payment.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Real-client tests against a local JDK HttpServer.
 *
 * <p><b>Validates: Requirements 5.6, 17.2, 17.3, 17.8, 17.18</b>
 */
class RealFlutterwaveClientTest {

    private static final String SECRET = "FLWSECK_TEST-secret";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private record Captured(String method, String path, String query, String auth, String contentType, String body) {}

    private HttpServer server;
    private ExecutorService executor;
    private final List<Captured> captured = new CopyOnWriteArrayList<>();
    private volatile int replyStatus = 200;
    private volatile String replyBody = "{}";
    private volatile long delayMillis = 0;
    private RealFlutterwaveClient client;

    @BeforeEach
    void start() throws IOException {
        executor = Executors.newCachedThreadPool();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(executor);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            captured.add(new Captured(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                    exchange.getRequestURI().getRawQuery(), exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("Content-Type"), body));
            if (delayMillis > 0) {
                try {
                    Thread.sleep(delayMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            byte[] bytes = replyBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            try {
                exchange.sendResponseHeaders(replyStatus, bytes.length == 0 ? -1 : bytes.length);
                if (bytes.length > 0) {
                    exchange.getResponseBody().write(bytes);
                }
            } catch (IOException ignored) {
                // client gave up (timeout test)
            } finally {
                exchange.close();
            }
        });
        server.start();
        FlutterwaveProperties props = new FlutterwaveProperties();
        props.setSecretKey(SECRET);
        props.setWebhookSecretHash("hash");
        props.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        client = new RealFlutterwaveClient(props);
    }

    @AfterEach
    void stop() {
        server.stop(0);
        executor.shutdownNow();
    }

    private static InitiatePaymentRequest request(long kobo) {
        return new InitiatePaymentRequest("ref-123", kobo, "NGN", "https://kiosq.example/orders/1",
                "Ada Buyer", "08012345678", "order-ab12cd@usekiosq.shop");
    }

    private static String okInitReply(String link) {
        return "{\"status\":\"success\",\"message\":\"Hosted Link\",\"data\":{\"link\":\"" + link + "\"}}";
    }

    private static String verifyReply(String amountToken) {
        return "{\"status\":\"success\",\"message\":\"ok\",\"data\":{\"status\":\"successful\",\"tx_ref\":\"ref-123\","
                + "\"currency\":\"NGN\",\"amount\":" + amountToken + "}}";
    }

    // ---- initiation request ----

    @Test
    void initiationSendsExpectedPathHeaderAndBody() throws Exception {
        replyBody = okInitReply("https://checkout.flutterwave.com/v3/hosted/pay/abc");

        InitiatePaymentResponse response = client.initiatePayment(request(150050));

        assertThat(response.checkoutLink()).isEqualTo("https://checkout.flutterwave.com/v3/hosted/pay/abc");
        assertThat(captured).hasSize(1);
        Captured c = captured.get(0);
        assertThat(c.method()).isEqualTo("POST");
        assertThat(c.path()).isEqualTo("/v3/payments");
        assertThat(c.auth()).isEqualTo("Bearer " + SECRET);
        assertThat(c.contentType()).startsWith("application/json");

        JsonNode json = MAPPER.readTree(c.body());
        assertThat(json.get("tx_ref").asText()).isEqualTo("ref-123");
        assertThat(json.get("currency").asText()).isEqualTo("NGN");
        assertThat(json.get("redirect_url").asText()).isEqualTo("https://kiosq.example/orders/1");
        assertThat(json.has("payment_options")).isFalse();
        assertThat(c.body()).doesNotContain("payment_options");
        JsonNode customer = json.get("customer");
        assertThat(customer.get("email").asText()).isEqualTo("order-ab12cd@usekiosq.shop");
        assertThat(customer.get("name").asText()).isEqualTo("Ada Buyer");
        assertThat(customer.get("phonenumber").asText()).isEqualTo("08012345678");
    }

    @Test
    void amountIsUnquotedPlainJsonNumber() throws Exception {
        replyBody = okInitReply("https://checkout.flutterwave.com/x");
        long[] amounts = {0L, 1L, 99L, 100L, 150050L, 5_000_000L, 1_000_000_000_000L};
        String[] tokens = {"0.00", "0.01", "0.99", "1.00", "1500.50", "50000.00", "10000000000.00"};

        for (int i = 0; i < amounts.length; i++) {
            client.initiatePayment(request(amounts[i]));
            String body = captured.get(i).body();
            assertThat(body).contains("\"amount\":" + tokens[i] + ",");
            JsonNode amount = MAPPER.readTree(body).get("amount");
            assertThat(amount.isNumber()).isTrue();
            assertThat(body).doesNotContainPattern("\"amount\":\\s*\"");
            assertThat(body).doesNotContainPattern("\"amount\":[^,}]*[eE]");
        }
    }

    // ---- initiation reply ----

    @Test
    void rejectsNonHttpsLink() {
        replyBody = okInitReply("http://checkout.flutterwave.com/x");
        assertThatThrownBy(() -> client.initiatePayment(request(1000))).isInstanceOf(PaymentInitiationException.class);
    }

    @Test
    void rejectsBlankOrMissingLink() {
        replyBody = okInitReply("   ");
        assertThatThrownBy(() -> client.initiatePayment(request(1000))).isInstanceOf(PaymentInitiationException.class);

        replyBody = "{\"status\":\"success\",\"data\":{}}";
        assertThatThrownBy(() -> client.initiatePayment(request(1000))).isInstanceOf(PaymentInitiationException.class);

        replyBody = "{\"status\":\"success\"}";
        assertThatThrownBy(() -> client.initiatePayment(request(1000))).isInstanceOf(PaymentInitiationException.class);
    }

    @Test
    void rejectsStatusOtherThanSuccess() {
        replyBody = "{\"status\":\"error\",\"data\":{\"link\":\"https://checkout.flutterwave.com/x\"}}";
        assertThatThrownBy(() -> client.initiatePayment(request(1000))).isInstanceOf(PaymentInitiationException.class);
    }

    @Test
    void initiationNon2xxIsReportedWithoutLeakingSecretOrBody() {
        replyStatus = 401;
        replyBody = "{\"status\":\"error\",\"message\":\"secret-detail\"}";
        assertThatThrownBy(() -> client.initiatePayment(request(1000)))
                .isInstanceOf(PaymentInitiationException.class)
                .hasMessageContaining("401")
                .hasMessageNotContaining(SECRET)
                .hasMessageNotContaining("secret-detail");

        replyStatus = 500;
        assertThatThrownBy(() -> client.initiatePayment(request(1000)))
                .isInstanceOf(PaymentInitiationException.class)
                .hasMessageContaining("500");
    }

    // ---- verify ----

    @Test
    void verifyUsesPathBearerAndParsesConfirmedReply() {
        replyBody = verifyReply("1500.5");

        VerifyResult result = client.verify("ref-123");

        Captured c = captured.get(0);
        assertThat(c.method()).isEqualTo("GET");
        assertThat(c.path()).isEqualTo("/v3/transactions/verify_by_reference");
        assertThat(c.query()).isEqualTo("tx_ref=ref-123");
        assertThat(c.auth()).isEqualTo("Bearer " + SECRET);
        assertThat(result).isEqualTo(new VerifyResult("successful", 150050L, "NGN", "ref-123"));
    }

    @Test
    void verifyAcceptsWholeAndTwoDecimalAmounts() {
        replyBody = verifyReply("2500");
        assertThat(client.verify("ref-123").amountKobo()).isEqualTo(250000L);
        replyBody = verifyReply("2500.00");
        assertThat(client.verify("ref-123").amountKobo()).isEqualTo(250000L);
    }

    @Test
    void verifyRejectsFractionalKoboAmount() {
        for (String token : new String[] {"1500.505", "0.001", "10.999"}) {
            replyBody = verifyReply(token);
            assertThatThrownBy(() -> client.verify("ref-123"))
                    .as(token)
                    .isInstanceOf(PaymentVerificationException.class);
        }
    }

    @Test
    void verifyRejectsUnusableReplies() {
        String[] bad = {
            "",
            "not json",
            "{\"status\":\"error\",\"data\":{\"status\":\"successful\",\"tx_ref\":\"r\",\"currency\":\"NGN\",\"amount\":10}}",
            "{\"status\":\"success\"}",
            "{\"status\":\"success\",\"data\":{\"status\":\"successful\",\"tx_ref\":\"r\",\"currency\":\"NGN\",\"amount\":\"10\"}}",
            "{\"status\":\"success\",\"data\":{\"status\":\"successful\",\"tx_ref\":\"r\",\"currency\":\"NGN\"}}",
            "{\"status\":\"success\",\"data\":{\"status\":\"successful\",\"tx_ref\":\"r\",\"currency\":\"NGN\",\"amount\":-5}}"
        };
        for (String reply : bad) {
            replyBody = reply;
            assertThatThrownBy(() -> client.verify("ref-123"))
                    .as(reply)
                    .isInstanceOf(PaymentVerificationException.class);
        }
    }

    @Test
    void verifyNon2xxIsReportedWithoutLeakingSecret() {
        replyStatus = 404;
        replyBody = "{\"status\":\"error\"}";
        assertThatThrownBy(() -> client.verify("ref-123"))
                .isInstanceOf(PaymentVerificationException.class)
                .hasMessageContaining("404")
                .hasMessageNotContaining(SECRET);

        replyStatus = 503;
        assertThatThrownBy(() -> client.verify("ref-123"))
                .isInstanceOf(PaymentVerificationException.class)
                .hasMessageContaining("503");
    }

    @Test
    void unreachableServerFailsAsVerificationError() {
        server.stop(0);
        assertThatThrownBy(() -> client.verify("ref-123")).isInstanceOf(PaymentVerificationException.class);
        assertThatThrownBy(() -> client.initiatePayment(request(1000))).isInstanceOf(PaymentInitiationException.class);
    }

    // ---- 10 second ceiling ----

    @Test
    void timeoutsStayUnderTenSecondCeiling() {
        assertThat(RealFlutterwaveClient.CONNECT_TIMEOUT.plus(RealFlutterwaveClient.READ_TIMEOUT).toMillis())
                .isLessThanOrEqualTo(10_000L);

        delayMillis = 15_000;
        replyBody = verifyReply("10");

        long start = System.nanoTime();
        assertThatThrownBy(() -> client.verify("ref-123")).isInstanceOf(PaymentVerificationException.class);
        long verifyMillis = (System.nanoTime() - start) / 1_000_000;
        assertThat(verifyMillis).isLessThan(10_000L);

        start = System.nanoTime();
        assertThatThrownBy(() -> client.initiatePayment(request(1000))).isInstanceOf(PaymentInitiationException.class);
        long initMillis = (System.nanoTime() - start) / 1_000_000;
        assertThat(initMillis).isLessThan(10_000L);
    }
}
