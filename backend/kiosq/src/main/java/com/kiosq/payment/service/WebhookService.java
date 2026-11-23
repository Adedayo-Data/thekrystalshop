package com.kiosq.payment.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kiosq.audit.service.AuditService;
import com.kiosq.common.Actor;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.payment.client.FlutterwaveProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * Handles the Flutterwave webhook. The signature header is checked before the body is parsed. The webhook amount
 * and status are never used to mark an order PAID: only the verify call inside
 * {@link PaymentConfirmationService} decides. Neither the secret nor the body is logged or stored.
 */
@Service
public class WebhookService {

    public static final String ACTION_WEBHOOK_REJECTED = "WEBHOOK_REJECTED";
    public static final String ACTION_WEBHOOK_UNKNOWN_REFERENCE = "WEBHOOK_UNKNOWN_REFERENCE";
    public static final String ACTION_WEBHOOK_VERIFICATION_FAILED = "WEBHOOK_VERIFICATION_FAILED";

    private static final String CHARGE_EVENT = "charge.completed";
    private static final String SUCCESS_STATUS = "successful";

    private final FlutterwaveProperties properties;
    private final PaymentConfirmationService confirmationService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public WebhookService(FlutterwaveProperties properties, PaymentConfirmationService confirmationService,
                          AuditService auditService, ObjectMapper objectMapper) {
        this.properties = properties;
        this.confirmationService = confirmationService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    /** Processes one webhook call. Returns normally for every 200 case; throws {@link ApiException} otherwise. */
    public void handle(String signatureHeader, String rawBody) {
        if (!signatureMatches(signatureHeader)) {
            auditService.record(null, ACTION_WEBHOOK_REJECTED, null, null, Actor.webhook(),
                    Map.of("reason", "invalid or missing signature"));
            throw new ApiException(ErrorCode.UNAUTHORIZED, "The webhook signature is not valid.");
        }

        JsonNode root = parse(rawBody);
        String reference = text(root.path("data").path("tx_ref"));
        if (reference == null) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "The webhook has no payment reference.");
        }

        boolean successfulCharge = CHARGE_EVENT.equals(text(root.path("event")))
                && SUCCESS_STATUS.equalsIgnoreCase(text(root.path("data").path("status")));
        if (!successfulCharge) {
            return;
        }

        ConfirmOutcome outcome = confirmationService.confirm(reference, PaymentConfirmationService.Source.WEBHOOK);
        switch (outcome) {
            case ConfirmOutcome.NotFound ignored -> {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("paymentReference", reference);
                auditService.recordOnce("unknown-ref:" + reference, null, ACTION_WEBHOOK_UNKNOWN_REFERENCE,
                        Actor.webhook(), details);
            }
            case ConfirmOutcome.Unavailable unavailable -> {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("paymentReference", reference);
                auditService.record(unavailable.orderId(), ACTION_WEBHOOK_VERIFICATION_FAILED, null, null,
                        Actor.webhook(), details);
                throw new ApiException(ErrorCode.PAYMENT_VERIFICATION_UNAVAILABLE);
            }
            case ConfirmOutcome.ReferenceInUse ignored ->
                    throw new ApiException(ErrorCode.PAYMENT_REFERENCE_IN_USE);
            case ConfirmOutcome.Confirmed ignored -> { }
            case ConfirmOutcome.AlreadyProcessed ignored -> { }
            case ConfirmOutcome.Flagged ignored -> { }
            case ConfirmOutcome.NotConfirmed ignored -> { }
            case ConfirmOutcome.NoPaymentFound ignored -> { }
        }
    }

    private boolean signatureMatches(String header) {
        String expected = properties.getWebhookSecretHash();
        if (header == null || header.isEmpty() || expected == null || expected.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(header.getBytes(StandardCharsets.UTF_8),
                expected.getBytes(StandardCharsets.UTF_8));
    }

    private JsonNode parse(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "The webhook body is not valid JSON.");
        }
        try {
            JsonNode node = objectMapper.readTree(rawBody);
            if (node == null || !node.isObject()) {
                throw new ApiException(ErrorCode.VALIDATION_ERROR, "The webhook body is not valid JSON.");
            }
            return node;
        } catch (JsonProcessingException e) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "The webhook body is not valid JSON.");
        }
    }

    private static String text(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        String value = node.asText();
        return value.isBlank() ? null : value;
    }
}
