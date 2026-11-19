package com.kiosq.order.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TokenServiceTest {

    private final TokenService service = new TokenService();

    @Test
    void issuesUrlSafeTokenOf43CharsAndStores64HexHash() {
        TokenService.IssuedToken t = service.issue();
        assertEquals(43, t.token().length());
        assertTrue(t.token().matches("[A-Za-z0-9_-]+"));
        assertTrue(t.hash().matches("[0-9a-f]{64}"));
        assertNotEquals(t.token(), t.hash());
        assertNotEquals(t.token(), service.issue().token());
    }

    @Test
    void matchesOnlyTheIssuedToken() {
        TokenService.IssuedToken t = service.issue();
        assertTrue(service.matches(t.token(), t.hash()));
        assertFalse(service.matches(service.issue().token(), t.hash()));
        assertFalse(service.matches(null, t.hash()));
        assertFalse(service.matches(" ", t.hash()));
    }

    @Test
    void phoneIsNormalisedAndValidated() {
        assertEquals("08012345678", OrderService.normalizePhone("0801 234-5678"));
        assertEquals("+2348012345678", OrderService.normalizePhone("+234 801 234 5678"));
        assertNull(OrderService.normalizePhone("12345"));
        assertNull(OrderService.normalizePhone("0601234567"));
        assertNull(OrderService.normalizePhone(null));
    }
}
