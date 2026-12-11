package com.kiosq;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import com.kiosq.support.AbstractPostgresIT;

/** Full Spring context starts against Testcontainers PostgreSQL (needs Docker). */
@AutoConfigureMockMvc
class KiosqApplicationIT extends AbstractPostgresIT {

    @Autowired
    private MockMvc mvc;

    @Test
    void contextLoads() {
    }

    /** Uptime pings and the Render health check use this path, so it must be public and never check the database. */
    @Test
    void livenessIsPublicAndDoesNotIncludeTheDatabase() throws Exception {
        mvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.db").doesNotExist());
    }
}
