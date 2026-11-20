package com.kiosq.order.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.common.PhoneNormalizer;
import com.kiosq.order.dto.RecoverTokenResponse;
import com.kiosq.order.service.RecoverTokenService;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/orders")
public class OrderTokenRecoveryController {

    private final RecoverTokenService service;

    public OrderTokenRecoveryController(RecoverTokenService service) {
        this.service = service;
    }

    @PostMapping("/{id}/recover-token")
    public RecoverTokenResponse recover(@PathVariable("id") String id,
                                        @RequestBody(required = false) JsonNode body) {
        String phone = validatedPhone(body);
        return service.recover(parseId(id), phone);
    }

    private static String validatedPhone(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw invalid();
        }
        JsonNode node = body.get("buyerPhone");
        if (node == null || !node.isTextual() || node.asText().isBlank()) {
            throw invalid();
        }
        String phone = PhoneNormalizer.normalize(node.asText());
        if (phone == null) {
            throw invalid();
        }
        return phone;
    }

    private static UUID parseId(String id) {
        try {
            return UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static ApiException invalid() {
        return new ApiException(ErrorCode.VALIDATION_ERROR, "Enter the phone number you used at checkout.");
    }
}
