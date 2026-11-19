package com.kiosq.payment.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class InitiationReplyParserPropertyTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** A generated reply and the link the parser must return, or null when it must reject. */
    record Reply(String body, String expectedLink) {
    }

    @Provide
    Arbitrary<Reply> replies() {
        Arbitrary<String> path = Arbitraries.strings().alpha().numeric().ofMinLength(1).ofMaxLength(30);
        Arbitrary<String> goodLink = path.map(p -> "https://checkout.flutterwave.com/v3/hosted/pay/" + p);
        Arbitrary<String> badLink = Arbitraries.oneOf(
                path.map(p -> "http://checkout.example/" + p),
                path.map(p -> "HTTPS://checkout.example/" + p),
                path.map(p -> " https://checkout.example/" + p),
                path.map(p -> "ftp://checkout.example/" + p),
                path,
                Arbitraries.of("", " ", "   ", "\t", "\n"));

        Arbitrary<Reply> valid = goodLink.map(l -> new Reply(build("success", "link", l, true), l));
        Arbitrary<Reply> badLinkReply = badLink.map(l -> new Reply(build("success", "link", l, true), null));
        Arbitrary<Reply> wrongStatus = Arbitraries.of("error", "Success", "SUCCESS", "failed", "", " success", "ok")
                .flatMap(s -> goodLink.map(l -> new Reply(build(s, "link", l, true), null)));
        Arbitrary<Reply> missingStatus = goodLink.map(l -> new Reply(build(null, "link", l, true), null));
        Arbitrary<Reply> missingLink = Arbitraries.of(
                "{\"status\":\"success\",\"data\":{}}",
                "{\"status\":\"success\",\"data\":{\"link\":null}}",
                "{\"status\":\"success\",\"data\":{\"link\":123}}",
                "{\"status\":\"success\",\"data\":{\"link\":{\"a\":1}}}",
                "{\"status\":\"success\",\"data\":null}",
                "{\"status\":\"success\",\"data\":\"https://x.test\"}",
                "{\"status\":\"success\"}",
                "{\"status\":\"success\",\"link\":\"https://x.test/a\"}")
                .map(b -> new Reply(b, null));
        Arbitrary<Reply> notJson = Arbitraries.oneOf(
                Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(20),
                Arbitraries.of("", " ", "{", "{\"status\":\"success\",", "<html>502</html>", "null", "[]", "\"success\"",
                        "42", "[{\"status\":\"success\",\"data\":{\"link\":\"https://x.test\"}}]"))
                .map(b -> new Reply(b, null));

        return Arbitraries.frequencyOf(
                net.jqwik.api.Tuple.of(4, valid),
                net.jqwik.api.Tuple.of(2, badLinkReply),
                net.jqwik.api.Tuple.of(2, wrongStatus),
                net.jqwik.api.Tuple.of(1, missingStatus),
                net.jqwik.api.Tuple.of(1, missingLink),
                net.jqwik.api.Tuple.of(2, notJson));
    }

    private static String build(String status, String linkKey, String link, boolean withData) {
        ObjectNode root = MAPPER.createObjectNode();
        if (status != null) {
            root.put("status", status);
        }
        root.put("message", "Hosted Link");
        if (withData) {
            root.putObject("data").put(linkKey, link);
        }
        return root.toString();
    }

    // Feature: order-lifecycle-escrow, Property 35: Initiation reply validation
    // Validates: Requirements 16.21
    @Property(tries = 1000)
    void parserAcceptsOnlySuccessWithHttpsLink(@ForAll("replies") Reply reply) {
        if (reply.expectedLink() != null) {
            assertEquals(reply.expectedLink(), InitiationReplyParser.parse(reply.body()));
        } else {
            assertThrows(PaymentInitiationException.class, () -> InitiationReplyParser.parse(reply.body()));
        }
    }

    // Feature: order-lifecycle-escrow, Property 35: Initiation reply validation (null body)
    // Validates: Requirements 16.21
    @Property(tries = 1)
    void nullBodyIsRejected() {
        assertThrows(PaymentInitiationException.class, () -> InitiationReplyParser.parse(null));
    }
}
