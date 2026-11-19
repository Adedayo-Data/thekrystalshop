package com.kiosq.payment.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class CustomerEmailAliasPropertyTest {

    @Provide
    Arbitrary<UUID> uuids() {
        return Arbitraries.randomValue(r -> new UUID(r.nextLong(), r.nextLong()));
    }

    @Provide
    Arbitrary<List<UUID>> orders() {
        return uuids().list().ofSize(500);
    }

    @Provide
    Arbitrary<String> domains() {
        Arbitrary<String> label = Arbitraries.strings().withChars("abcdefghijklmnopqrstuvwxyz0123456789-")
                .ofMinLength(1).ofMaxLength(10);
        return label.list().ofMinSize(1).ofMaxSize(3).map(l -> String.join(".", l));
    }

    // Feature: order-lifecycle-escrow, Property 34: Customer email alias format and uniqueness
    // Validates: Requirements 16.19, 17.15
    @Property(tries = 500)
    void aliasHasExpectedFormat(@ForAll("uuids") UUID id, @ForAll("domains") String domain) {
        String expectedShort = id.toString().replace("-", "").substring(0, 12).toLowerCase();
        String alias = CustomerEmailAlias.forOrder(id, domain);
        assertEquals("order-" + expectedShort + "@" + domain, alias);
        assertTrue(alias.matches("^order-[0-9a-f]{12}@[a-z0-9.-]+$"), alias);
    }

    // Feature: order-lifecycle-escrow, Property 34: Customer email alias format and uniqueness
    // Validates: Requirements 16.19, 17.15
    @Property(tries = 500)
    void aliasesAreDistinctWhenShortIdsDiffer(@ForAll("orders") List<UUID> orders) {
        Map<String, String> byAlias = new HashMap<>();
        for (UUID id : orders) {
            String shortId = id.toString().replace("-", "").substring(0, 12);
            String alias = CustomerEmailAlias.forOrder(id, "usekiosq.shop");
            String previous = byAlias.put(alias, shortId);
            if (previous != null) {
                assertEquals(previous, shortId, "alias collision between different short ids");
            }
        }
    }
}
