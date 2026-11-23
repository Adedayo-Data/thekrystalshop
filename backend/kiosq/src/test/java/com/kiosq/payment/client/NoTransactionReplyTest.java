package com.kiosq.payment.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClientResponseException;

class NoTransactionReplyTest {

    private static RestClientResponseException reply(int status, String body) {
        return new RestClientResponseException("x", status, "x", new HttpHeaders(),
                body.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
    }

    @Test
    void aMissingTransactionReplyIsRecognised() {
        String body = "{\"status\":\"error\",\"message\":\"No transaction was found for this transaction reference\",\"data\":null}";
        assertThat(RealFlutterwaveClient.isNoTransactionReply(reply(400, body))).isTrue();
        assertThat(RealFlutterwaveClient.isNoTransactionReply(reply(404, body))).isTrue();
    }

    @Test
    void serverErrorsAndOtherRejectionsAreNotTreatedAsMissing() {
        String body = "{\"status\":\"error\",\"message\":\"No transaction was found for this transaction reference\"}";
        assertThat(RealFlutterwaveClient.isNoTransactionReply(reply(500, body))).isFalse();
        assertThat(RealFlutterwaveClient.isNoTransactionReply(reply(503, body))).isFalse();
        assertThat(RealFlutterwaveClient.isNoTransactionReply(reply(401, "{\"message\":\"Invalid authorization key\"}"))).isFalse();
        assertThat(RealFlutterwaveClient.isNoTransactionReply(reply(400, "{\"message\":\"Bad request\"}"))).isFalse();
    }
}
