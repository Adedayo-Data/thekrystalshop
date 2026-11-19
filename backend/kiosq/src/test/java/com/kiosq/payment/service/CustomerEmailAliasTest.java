package com.kiosq.payment.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class CustomerEmailAliasTest {

    @Test
    void buildsAliasFromFirst12HexCharsOfUuid() {
        UUID id = UUID.fromString("0A1B2C3D-4E5F-6789-abcd-ef0123456789");
        assertEquals("0a1b2c3d4e5f".substring(0, 12), CustomerEmailAlias.shortId(id));
        assertEquals("order-0a1b2c3d4e5f@usekiosq.shop", CustomerEmailAlias.forOrder(id, "usekiosq.shop"));
        assertTrue(CustomerEmailAlias.forOrder(id, "usekiosq.shop")
                .matches("^order-[0-9a-f]{12}@[a-z0-9.-]+$"));
    }

    @Test
    void acceptsValidDomain() {
        assertEquals("usekiosq.shop", CustomerEmailAlias.validateDomain("usekiosq.shop"));
    }

    @Test
    void rejectsBlankOrInvalidDomainNamingVariable() {
        for (String bad : new String[] {null, "", "  ", "UseKiosq.shop", "a b.com", "a@b.com", "x_y.com"}) {
            IllegalStateException ex = assertThrows(IllegalStateException.class,
                    () -> CustomerEmailAlias.validateDomain(bad));
            assertTrue(ex.getMessage().contains("ORDER_EMAIL_DOMAIN"));
        }
    }
}
