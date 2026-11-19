package com.kiosq.payment.client;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kiosq.payment.service.NairaAmount;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Builds the Flutterwave v3 /payments request body. {@code amount} is a plain JSON
 * number (never a string, never exponent form). There is no {@code payment_options}
 * field, so Flutterwave's default methods apply.
 */
public final class InitiationRequestBodyWriter {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(JsonGenerator.Feature.WRITE_BIGDECIMAL_AS_PLAIN);

    private InitiationRequestBodyWriter() {
    }

    public static String write(String paymentReference, long totalKobo, String currency, String redirectUrl,
            String customerName, String customerPhone, String customerEmail) {
        Map<String, Object> customer = new LinkedHashMap<>();
        customer.put("email", customerEmail);
        customer.put("name", customerName);
        customer.put("phonenumber", customerPhone);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("tx_ref", paymentReference);
        body.put("amount", new BigDecimal(NairaAmount.fromKobo(totalKobo)));
        body.put("currency", currency);
        body.put("redirect_url", redirectUrl);
        body.put("customer", customer);
        try {
            return MAPPER.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            throw new PaymentInitiationException("Could not build the payment request", e);
        }
    }
}
