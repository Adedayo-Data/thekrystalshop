package com.kiosq.payment.client;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Pure parser for the Flutterwave v3 initiation reply. Accepts only a JSON body with
 * status "success" and a non-blank data.link that starts with https://.
 */
public final class InitiationReplyParser {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private InitiationReplyParser() {
    }

    /** Returns the checkout link or throws {@link PaymentInitiationException}. */
    public static String parse(String body) {
        if (body == null || body.isBlank()) {
            throw invalid();
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(body);
        } catch (JsonProcessingException e) {
            throw invalid();
        }
        if (root == null || !root.isObject()) {
            throw invalid();
        }
        JsonNode status = root.get("status");
        if (status == null || !status.isTextual() || !"success".equals(status.asText())) {
            throw invalid();
        }
        JsonNode data = root.get("data");
        if (data == null || !data.isObject()) {
            throw invalid();
        }
        JsonNode link = data.get("link");
        if (link == null || !link.isTextual()) {
            throw invalid();
        }
        String value = link.asText();
        if (value.isBlank() || !value.startsWith("https://")) {
            throw invalid();
        }
        return value;
    }

    private static PaymentInitiationException invalid() {
        return new PaymentInitiationException("Unusable payment initiation reply");
    }
}
