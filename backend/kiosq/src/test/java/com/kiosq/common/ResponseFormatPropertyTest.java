package com.kiosq.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kiosq.admin.dto.DisputeView;
import com.kiosq.admin.dto.MarkPaidResponse;
import com.kiosq.admin.dto.PayoutQueueItem;
import com.kiosq.order.dto.CreateOrderResponse;
import com.kiosq.order.dto.DispatchResponse;
import com.kiosq.order.dto.OrderView;
import com.kiosq.order.entity.DeliveryMethod;
import com.kiosq.order.entity.OrderState;
import com.kiosq.product.dto.PublicProductView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.lang.reflect.RecordComponent;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Response format properties. Standalone MockMvc, no database. The ObjectMapper is built with the same
 * customizer that production uses (JsonConfig).
 */
class ResponseFormatPropertyTest {

    private static final ObjectMapper MAPPER = buildMapper();
    private static final MockMvc MVC = MockMvcBuilders.standaloneSetup(new ProbeController())
            .setControllerAdvice(new GlobalExceptionHandler())
            .setMessageConverters(new MappingJackson2HttpMessageConverter(MAPPER))
            .build();

    private static ObjectMapper buildMapper() {
        Jackson2ObjectMapperBuilder builder = Jackson2ObjectMapperBuilder.json();
        new JsonConfig().kiosqJsonCustomizer().customize(builder);
        return builder.build();
    }

    // ---- probe controller ----

    record ProbeBody(@NotBlank String name) {
    }

    @RestController
    static class ProbeController {
        @GetMapping("/probe/throw")
        public String boom(@RequestParam("kind") int kind, @RequestParam("text") String text) throws Exception {
            ErrorCode[] codes = ErrorCode.values();
            throw switch (kind % 8) {
                case 0 -> new ApiException(codes[Math.floorMod(text.hashCode(), codes.length)]);
                case 1 -> new IllegalStateException(text + " at com.kiosq.order.service.OrderService.java:42");
                case 2 -> new DataIntegrityViolationException(
                        "could not execute statement; SQL [insert into orders ...]; " + text,
                        new SQLException("ERROR: duplicate key value violates unique constraint \"uq_x\""));
                case 3 -> new NullPointerException("/home/app/src/Main.java " + text);
                case 4 -> new OptimisticLockingFailureException("Row was updated: " + text);
                case 5 -> new AccessDeniedException("Access denied for " + text);
                case 6 -> new BadCredentialsException("Bad credentials " + text);
                default -> new Exception("java.lang.RuntimeException: " + text);
            };
        }

        @PostMapping("/probe/body")
        public String body(@Valid @RequestBody ProbeBody body) {
            return body.name();
        }

        @GetMapping("/probe/typed/{id}")
        public String typed(@PathVariable("id") int id) {
            return "ok";
        }

        @GetMapping("/probe/product")
        public PublicProductView product(@RequestParam("price") long price) {
            return new PublicProductView(UUID.randomUUID(), "Bag", "Nice", "https://img/x.png", price);
        }

        @GetMapping("/probe/time")
        public CreateOrderResponse time(@RequestParam("millis") long millis, @RequestParam("nanos") int nanos) {
            return new CreateOrderResponse(UUID.randomUUID(), "tok", 100L, Instant.ofEpochSecond(millis, nanos));
        }
    }

    // ---- Property 23 ----

    // Feature: order-lifecycle-escrow, Property 23: Error shape
    // Validates: Requirements 2.9, 15.1, 15.2
    @Property(tries = 200)
    void everyThrownErrorIsExactlyCodeAndMessage(
            @ForAll("kinds") int kind, @ForAll("texts") String text) throws Exception {
        String raw = MVC.perform(get("/probe/throw").param("kind", String.valueOf(kind)).param("text", text))
                .andReturn().getResponse().getContentAsString();
        assertErrorShape(raw);
    }

    // Feature: order-lifecycle-escrow, Property 23: Error shape
    // Validates: Requirements 2.9, 15.1, 15.2
    @Property(tries = 100)
    void validationAndBadRequestErrorsHaveTheSameShape(@ForAll("texts") String text) throws Exception {
        assertErrorShape(MVC.perform(post("/probe/body").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}")).andReturn().getResponse().getContentAsString());
        assertErrorShape(MVC.perform(post("/probe/body").contentType(MediaType.APPLICATION_JSON)
                        .content("{not json " + text.replace("\"", "") + "")).andReturn().getResponse()
                .getContentAsString());
        assertErrorShape(MVC.perform(get("/probe/typed/abc" + Math.abs(text.hashCode()))).andReturn().getResponse()
                .getContentAsString());
    }

    private static void assertErrorShape(String raw) throws Exception {
        JsonNode node = MAPPER.readTree(raw);
        assertThat(node.isObject()).isTrue();
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        assertThat(names).containsExactlyInAnyOrder("code", "message");
        assertThat(node.get("code").isTextual()).isTrue();
        assertThat(node.get("message").isTextual()).isTrue();
        assertThat(Set.of(codeNames())).contains(node.get("code").asText());
        assertThat(node.get("message").asText()).isNotBlank();
        String lower = raw.toLowerCase();
        for (String bad : List.of("exception", "stacktrace", "at com.", "at java.", ".java", "sql", "insert into",
                "duplicate key", "/home/", "org.springframework", "java.lang", "bad credentials", "access denied")) {
            assertThat(lower).as("leak %s in %s", bad, raw).doesNotContain(bad);
        }
    }

    private static String[] codeNames() {
        ErrorCode[] values = ErrorCode.values();
        String[] names = new String[values.length];
        for (int i = 0; i < values.length; i++) {
            names[i] = values[i].name();
        }
        return names;
    }

    @Provide
    Arbitrary<Integer> kinds() {
        return Arbitraries.integers().between(0, 7);
    }

    @Provide
    Arbitrary<String> texts() {
        return Arbitraries.strings().alpha().numeric().withChars(' ', '/', '.', '_').ofMinLength(0).ofMaxLength(60);
    }

    // ---- Property 24 ----

    // Feature: order-lifecycle-escrow, Property 24: Timestamps are ISO-8601 UTC
    // Validates: Requirements 15.3
    @Property(tries = 300)
    void instantsSerialiseAsIsoUtcWithZ(@ForAll("instants") Instant instant) throws Exception {
        JsonNode node = MAPPER.valueToTree(new DispatchResponse(UUID.randomUUID(), "DISPATCHED", "SELLER", instant));
        JsonNode ts = node.get("dispatchedAt");
        assertThat(ts.isTextual()).isTrue();
        assertThat(ts.asText()).endsWith("Z").matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,9})?Z");
        assertThat(Instant.parse(ts.asText())).isEqualTo(instant);
    }

    // Feature: order-lifecycle-escrow, Property 24: Timestamps are ISO-8601 UTC
    // Validates: Requirements 15.3
    @Property(tries = 100)
    void everyTimestampFieldInOrderViewAndAdminDtosIsIsoUtc(@ForAll("instants") Instant instant) throws Exception {
        UUID id = UUID.randomUUID();
        List<Object> dtos = List.of(
                new OrderView(id, OrderState.PAID, id, 100, 0, 100, "A", "B", DeliveryMethod.SELLER, instant, instant,
                        instant, instant, instant, instant, "1234"),
                new PayoutQueueItem(id, 1, 0, "Bank", "0123456789", "Name", instant),
                new MarkPaidResponse(id, "PAID_OUT", 1, 0, "REF", instant),
                new DisputeView(id, id, "DAMAGED", "n", List.of(), "OPEN", null, instant, instant));
        for (Object dto : dtos) {
            JsonNode node = MAPPER.valueToTree(dto);
            int seen = 0;
            Iterator<Map.Entry<String, JsonNode>> it = node.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                if (e.getKey().endsWith("At") || e.getKey().equals("inspectionDeadline")) {
                    seen++;
                    assertThat(e.getValue().isTextual()).as(e.getKey()).isTrue();
                    assertThat(e.getValue().asText()).endsWith("Z");
                    assertThat(Instant.parse(e.getValue().asText())).isEqualTo(instant);
                }
            }
            assertThat(seen).isPositive();
        }
    }

    // Feature: order-lifecycle-escrow, Property 24: Timestamps are ISO-8601 UTC
    // Validates: Requirements 15.3
    @Property(tries = 50)
    void timestampsInHttpResponsesEndWithZ(@ForAll("instants") Instant instant) throws Exception {
        String raw = MVC.perform(get("/probe/time").param("millis", String.valueOf(instant.getEpochSecond()))
                        .param("nanos", String.valueOf(instant.getNano())))
                .andReturn().getResponse().getContentAsString();
        String text = MAPPER.readTree(raw).get("expiresAt").asText();
        assertThat(text).endsWith("Z");
        assertThat(Instant.parse(text)).isEqualTo(instant);
    }

    @Provide
    Arbitrary<Instant> instants() {
        return Arbitraries.longs().between(0L, 4_102_444_800L)
                .flatMap(s -> Arbitraries.integers().between(0, 999_999_999).map(n -> Instant.ofEpochSecond(s, n)));
    }

    // ---- Property 25 ----

    // Feature: order-lifecycle-escrow, Property 25: Floor price never leaves the seller
    // Validates: Requirements 7.8, 15.9
    @Property(tries = 200)
    void publicDtosNeverCarryAFloorPrice(
            @ForAll("instants") Instant instant,
            @ForAll("texts") String text,
            @ForAll("sentinel") long sentinel) throws Exception {
        UUID id = UUID.randomUUID();
        List<Object> dtos = List.of(
                new PublicProductView(id, text, text, "https://img/x.png", 5_000),
                new CreateOrderResponse(id, "token", 5_000, instant),
                new OrderView(id, OrderState.DISPATCHED, id, 5_000, 0, 5_000, text, text, DeliveryMethod.COURIER,
                        instant, instant, instant, instant, instant, instant, "1234"),
                new DispatchResponse(id, "DISPATCHED", "SELLER", instant));
        for (Object dto : dtos) {
            for (RecordComponent c : dto.getClass().getRecordComponents()) {
                assertThat(c.getName().toLowerCase()).doesNotContain("floor");
            }
            String json = MAPPER.writeValueAsString(dto);
            assertThat(json.toLowerCase()).doesNotContain("floor");
            assertThat(fieldNames(MAPPER.readTree(json))).noneMatch(n -> n.toLowerCase().contains("floor"));
        }
        // sentinel is only a seller-private value; it must not be reachable from the public product response
        String viaHttp = MVC.perform(get("/probe/product").param("price", "5000")).andReturn().getResponse()
                .getContentAsString();
        assertThat(viaHttp.toLowerCase()).doesNotContain("floor");
        assertThat(fieldNames(MAPPER.readTree(viaHttp))).containsExactlyInAnyOrder(
                "id", "name", "description", "imageUrl", "priceKobo", "buyerFeeKobo", "totalKobo");
        assertThat(sentinel).isGreaterThan(0);
    }

    @Provide
    Arbitrary<Long> sentinel() {
        return Arbitraries.longs().between(1L, 10_000_000L);
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> out = new ArrayList<>();
        if (node.isObject()) {
            node.fields().forEachRemaining(e -> {
                out.add(e.getKey());
                out.addAll(fieldNames(e.getValue()));
            });
        } else if (node.isArray()) {
            node.forEach(n -> out.addAll(fieldNames(n)));
        }
        return out;
    }
}
