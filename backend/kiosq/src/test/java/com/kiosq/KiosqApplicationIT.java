package com.kiosq;

import org.junit.jupiter.api.Test;

import com.kiosq.support.AbstractPostgresIT;

/** Full Spring context starts against Testcontainers PostgreSQL (needs Docker). */
class KiosqApplicationIT extends AbstractPostgresIT {

    @Test
    void contextLoads() {
    }
}
