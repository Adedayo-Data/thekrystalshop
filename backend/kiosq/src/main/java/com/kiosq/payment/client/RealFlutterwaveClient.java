package com.kiosq.payment.client;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kiosq.payment.service.NairaAmount;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Flutterwave v3 client. One attempt per call, no retry. Never logs or puts into messages the
 * secret key, request or reply bodies, or customer data.
 */
@Component
@Profile("prod")
public class RealFlutterwaveClient implements FlutterwaveClient {

    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    static final Duration READ_TIMEOUT = Duration.ofSeconds(7);

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final RestClient restClient;

    public RealFlutterwaveClient(FlutterwaveProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(READ_TIMEOUT);
        this.restClient = RestClient.builder()
                .baseUrl(properties.getBaseUrl())
                .requestFactory(factory)
                .defaultHeader("Authorization", "Bearer " + properties.getSecretKey())
                .build();
    }

    @Override
    public InitiatePaymentResponse initiatePayment(InitiatePaymentRequest request) {
        String requestBody = InitiationRequestBodyWriter.write(
                request.paymentReference(), request.totalKobo(), request.currency(), request.redirectUrl(),
                request.customerName(), request.customerPhone(), request.customerEmail());
        String reply;
        try {
            reply = restClient.post()
                    .uri("/v3/payments")
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(requestBody)
                    .retrieve()
                    .body(String.class);
        } catch (RestClientResponseException e) {
            throw new PaymentInitiationException("Flutterwave rejected the payment request (HTTP "
                    + e.getStatusCode().value() + ")");
        } catch (ResourceAccessException e) {
            throw new PaymentInitiationException("Flutterwave could not be reached or timed out", e);
        } catch (RestClientException e) {
            throw new PaymentInitiationException("Flutterwave payment request failed");
        }
        return new InitiatePaymentResponse(InitiationReplyParser.parse(reply));
    }

    @Override
    public VerifyResult verify(String paymentReference) {
        String reply;
        try {
            reply = restClient.get()
                    .uri("/v3/transactions/verify_by_reference?tx_ref={ref}", paymentReference)
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(String.class);
        } catch (RestClientResponseException e) {
            if (isNoTransactionReply(e)) {
                throw new TransactionNotFoundException("Flutterwave has no transaction for this reference");
            }
            throw new PaymentVerificationException("Flutterwave rejected the verify request (HTTP "
                    + e.getStatusCode().value() + ")");
        } catch (ResourceAccessException e) {
            throw new PaymentVerificationException("Flutterwave could not be reached or timed out", e);
        } catch (RestClientException e) {
            throw new PaymentVerificationException("Flutterwave verify request failed");
        }
        return parseVerifyReply(reply);
    }

    /** True for the 4xx reply Flutterwave sends when no payment was ever started for the reference. */
    static boolean isNoTransactionReply(RestClientResponseException e) {
        int status = e.getStatusCode().value();
        if (status != 400 && status != 404) {
            return false;
        }
        String body = e.getResponseBodyAsString();
        if (body == null) {
            return false;
        }
        String lower = body.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("no transaction") || lower.contains("no ref cache");
    }

    /** Parses a verify reply into a {@link VerifyResult}; any defect throws {@link PaymentVerificationException}. */
    static VerifyResult parseVerifyReply(String body) {
        if (body == null || body.isBlank()) {
            throw unusable();
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(body);
        } catch (JsonProcessingException e) {
            throw unusable();
        }
        if (root == null || !root.isObject() || !isText(root.get("status"))
                || !"success".equals(root.get("status").asText())) {
            throw unusable();
        }
        JsonNode data = root.get("data");
        if (data == null || !data.isObject()) {
            throw unusable();
        }
        JsonNode status = data.get("status");
        JsonNode currency = data.get("currency");
        JsonNode reference = data.get("tx_ref");
        JsonNode amount = data.get("amount");
        if (!isText(status) || !isText(currency) || !isText(reference) || amount == null || !amount.isNumber()) {
            throw unusable();
        }
        long kobo;
        try {
            kobo = NairaAmount.toKobo(amount.decimalValue());
        } catch (IllegalArgumentException e) {
            throw unusable();
        }
        return new VerifyResult(status.asText(), kobo, currency.asText(), reference.asText());
    }

    private static boolean isText(JsonNode node) {
        return node != null && node.isTextual();
    }

    private static PaymentVerificationException unusable() {
        return new PaymentVerificationException("Unusable Flutterwave verify reply");
    }
}
