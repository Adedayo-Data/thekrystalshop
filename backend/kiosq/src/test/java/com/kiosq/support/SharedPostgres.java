package com.kiosq.support;

import org.flywaydb.core.Flyway;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * One PostgreSQL Testcontainer for the whole test JVM, started lazily on first use and stopped
 * by Ryuk. Shared by {@link AbstractPostgresIT} and by jqwik properties that run SQL without a
 * Spring context. Flyway migrates the schema once, when the container first starts.
 */
public final class SharedPostgres {

    private static final PostgreSQLContainer<?> CONTAINER;

    static {
        CONTAINER = new PostgreSQLContainer<>("postgres:16-alpine")
                .withDatabaseName("kiosq_test")
                .withUsername("kiosq")
                .withPassword("kiosq");
        CONTAINER.start();
        Flyway.configure()
                .dataSource(CONTAINER.getJdbcUrl(), CONTAINER.getUsername(), CONTAINER.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    private SharedPostgres() {
    }

    public static String jdbcUrl() {
        return CONTAINER.getJdbcUrl();
    }

    public static String username() {
        return CONTAINER.getUsername();
    }

    public static String password() {
        return CONTAINER.getPassword();
    }
}
