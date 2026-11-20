package com.kiosq.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kiosq.common.ratelimit.RateLimitedException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

class GlobalExceptionHandlerErrorTypesTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void rateLimitedReturns429WithRetryAfterAndTwoFieldBody() throws Exception {
        ResponseEntity<ErrorResponse> response = handler.handleRateLimited(new RateLimitedException(42));

        assertThat(response.getStatusCode().value()).isEqualTo(429);
        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("42");
        ErrorResponse body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.code()).isEqualTo("RATE_LIMITED");
        assertThat(body.message()).isEqualTo("Too many tries, wait a minute.");

        ObjectMapper mapper = new ObjectMapper();
        @SuppressWarnings("unchecked")
        Map<String, Object> json = mapper.readValue(mapper.writeValueAsString(body), Map.class);
        assertThat(new java.util.TreeSet<String>(json.keySet())).containsExactly("code", "message");
    }

    @Test
    void retryAfterIsAtLeastOneSecond() {
        ResponseEntity<ErrorResponse> response = handler.handleRateLimited(new RateLimitedException(0));

        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1");
    }

    @Test
    void productLimitExceededReturns422() {
        ResponseEntity<ErrorResponse> response =
                handler.handleApi(new ApiException(ErrorCode.PRODUCT_LIMIT_EXCEEDED));

        assertThat(response.getStatusCode().value()).isEqualTo(422);
        assertThat(response.getBody().code()).isEqualTo("PRODUCT_LIMIT_EXCEEDED");
        assertThat(response.getBody().message())
                .isEqualTo("You can have at most 20 products. Delete one to add another.");
    }

    @Test
    void existingCodesKeepStatusAndMessage() {
        assertExisting(ErrorCode.VALIDATION_ERROR, 400, "The request is not valid.");
        assertExisting(ErrorCode.CONFLICT, 409, "The order was changed by another request. Please try again.");
        assertExisting(ErrorCode.FORBIDDEN, 403, "You are not allowed to do this.");
        assertExisting(ErrorCode.UNAUTHORIZED, 401, "Please log in to continue.");
        assertExisting(ErrorCode.NOT_FOUND, 404, "We could not find what you asked for.");
        assertExisting(ErrorCode.ORDER_LIMIT_EXCEEDED, 422, "This order is above the maximum order value.");
        assertExisting(ErrorCode.INTERNAL_ERROR, 500, "Something went wrong. Please try again.");
    }

    private void assertExisting(ErrorCode code, int status, String message) {
        ResponseEntity<ErrorResponse> response = handler.handleApi(new ApiException(code));
        assertThat(response.getStatusCode().value()).isEqualTo(status);
        assertThat(response.getBody().code()).isEqualTo(code.name());
        assertThat(response.getBody().message()).isEqualTo(message);
    }
}
