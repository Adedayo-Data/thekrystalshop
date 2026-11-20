package com.kiosq.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kiosq.common.ratelimit.RateLimitedException;
import com.kiosq.order.dto.SellerOrderDetail;
import com.kiosq.order.dto.SellerOrderSummary;
import com.kiosq.order.entity.DeliveryMethod;
import com.kiosq.order.entity.OrderState;
import com.kiosq.seller.dto.DashboardSummary;
import com.kiosq.seller.dto.SellerProfile;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

/**
 * Feature: 02-mvp-auth-catalog, Property 21: Serialisation conventions.
 * Uses the production JsonConfig customizer on a plain ObjectMapper. No database, no Docker.
 *
 * <p><b>Validates: Requirements 9.5, 13.1, 13.4, 5.1</b>
 */
class SerialisationConventionsPropertyTest {
    private static final ObjectMapper MAPPER = buildMapper();

    private static ObjectMapper buildMapper() {
        Jackson2ObjectMapperBuilder builder = Jackson2ObjectMapperBuilder.json();
        new JsonConfig().kiosqJsonCustomizer().customize(builder);
        return builder.build();
    }

    @Provide
    Arbitrary<Instant> instants() {
        Arbitrary<Long> secs = Arbitraries.longs().between(0L, 4_102_444_800L);
        Arbitrary<Integer> nanos = Arbitraries.integers().between(0, 999_999_999);
        return net.jqwik.api.Combinators.combine(secs, nanos).as(Instant::ofEpochSecond);
    }

    @Provide
    Arbitrary<Instant> optInstants() {
        return instants().injectNull(0.4);
    }

    @Provide
    Arbitrary<Long> kobo() {
        return Arbitraries.longs().between(0L, 5_000_000_000L);
    }

    @Property(tries = 300)
    void summaryAndDetailSerialiseConventions(@ForAll("instants") Instant created,
                                              @ForAll("optInstants") Instant paid,
                                              @ForAll("optInstants") Instant dispatched,
                                              @ForAll("optInstants") Instant delivered,
                                              @ForAll("optInstants") Instant deadline,
                                              @ForAll("kobo") long total,
                                              @ForAll("kobo") long payout,
                                              @ForAll boolean withImage) throws Exception {
        UUID id = UUID.randomUUID();
        SellerOrderSummary summary = new SellerOrderSummary(id, UUID.randomUUID(), "Bag", OrderState.PAID, total,
                "Ada", created, paid, dispatched, delivered, null);
        SellerOrderDetail detail = new SellerOrderDetail(id, UUID.randomUUID(), "Bag", OrderState.PAID, total,
                "Ada", created, paid, dispatched, delivered, "08031234567", "1 Road", DeliveryMethod.SELLER,
                deadline, withImage ? "https://res.cloudinary.com/x/image/upload/a.jpg" : null, payout, false);

        for (Object dto : List.of(summary, detail)) {
            JsonNode n = MAPPER.readTree(MAPPER.writeValueAsString(dto));
            assertThat(n.get("totalKobo").isIntegralNumber()).isTrue();
            assertThat(n.get("totalKobo").asLong()).isEqualTo(total);
            assertThat(n.get("createdAt").isTextual()).isTrue();
            assertThat(n.get("createdAt").asText()).endsWith("Z");
            assertThat(Instant.parse(n.get("createdAt").asText())).isEqualTo(created);
            checkOptional(n, "paidAt", paid);
            checkOptional(n, "dispatchedAt", dispatched);
            checkOptional(n, "deliveredAt", delivered);
        }
        JsonNode d = MAPPER.readTree(MAPPER.writeValueAsString(detail));
        assertThat(d.get("payoutKobo").isIntegralNumber()).isTrue();
        assertThat(d.get("payoutKobo").asLong()).isEqualTo(payout);
        checkOptional(d, "inspectionDeadline", deadline);
        assertThat(d.has("productImageUrl")).isEqualTo(withImage);
        assertThat(d.has("pinLocked")).isTrue();
    }

    private static void checkOptional(JsonNode n, String field, Instant expected) {
        if (expected == null) {
            assertThat(n.has(field)).as(field + " omitted when null").isFalse();
        } else {
            assertThat(n.get(field).isTextual()).isTrue();
            assertThat(n.get(field).asText()).endsWith("Z");
            assertThat(Instant.parse(n.get(field).asText())).isEqualTo(expected);
        }
    }

    @Property(tries = 200)
    void sellerProfileKeepsNullBankFields(@ForAll("instants") Instant created,
                                          @ForAll boolean hasBank) throws Exception {
        SellerProfile p = new SellerProfile(UUID.randomUUID(), "a@b.com", "Ada", "Store", "08031234567",
                hasBank ? "GTB" : null, hasBank ? "0123456789" : null, hasBank ? "Ada O" : null, created);
        JsonNode n = MAPPER.readTree(MAPPER.writeValueAsString(p));
        for (String f : List.of("bankName", "accountNumber", "accountName")) {
            assertThat(n.has(f)).as(f + " present").isTrue();
            assertThat(n.get(f).isNull()).isEqualTo(!hasBank);
        }
        assertThat(n.get("createdAt").asText()).endsWith("Z");
        assertThat(Instant.parse(n.get("createdAt").asText())).isEqualTo(created);
        assertThat(n.has("passwordHash")).isFalse();
    }

    @Property(tries = 100)
    void dashboardAmountsAreIntegers(@ForAll("kobo") long a, @ForAll("kobo") long b,
                                     @ForAll("kobo") long c, @ForAll("kobo") long d) throws Exception {
        JsonNode n = MAPPER.readTree(MAPPER.writeValueAsString(new DashboardSummary(a, b, c, d)));
        assertThat(n.size()).isEqualTo(4);
        n.forEach(v -> assertThat(v.isIntegralNumber()).isTrue());
        assertThat(n.get("availablePayoutKobo").asLong()).isEqualTo(a);
    }

    @Property(tries = 200)
    void newErrorCodesSerialiseAsExactlyCodeAndMessage(@ForAll boolean limit,
                                                       @ForAll("waitSeconds") long waitSeconds) throws Exception {
        ApiException ex = limit ? new ApiException(ErrorCode.PRODUCT_LIMIT_EXCEEDED) : new RateLimitedException(waitSeconds);
        var response = limit
                ? new GlobalExceptionHandler().handleApi(ex)
                : new GlobalExceptionHandler().handleRateLimited((RateLimitedException) ex);
        String json = MAPPER.writeValueAsString(response.getBody());
        JsonNode n = MAPPER.readTree(json);
        List<String> fields = new ArrayList<>();
        n.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("code", "message");
        assertThat(n.get("code").asText()).isEqualTo(limit ? "PRODUCT_LIMIT_EXCEEDED" : "RATE_LIMITED");
        assertThat(json).doesNotContain("Exception", "com.kiosq", "SQL", "/home", ".java");
        assertThat(json).doesNotContainPattern("\\bat [a-z]+\\.[a-zA-Z.]+\\(");
    }

    @Provide
    Arbitrary<Long> waitSeconds() {
        return Arbitraries.longs().between(-5L, 900L);
    }
}
