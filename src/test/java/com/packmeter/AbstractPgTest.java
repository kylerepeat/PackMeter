package com.packmeter;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Base class for all integration tests.
 *
 * Default: starts a real PostgreSQL process via Zonky EmbeddedPostgres (no Docker needed).
 * Override with environment variables to run the identical suite against an external
 * database, e.g. the docker-compose one:
 *   POSTGRES_JDBC_URL=jdbc:postgresql://localhost:5432/packmeter
 *   POSTGRES_USER=packmeter
 *   POSTGRES_PASSWORD=packmeter
 *
 * The server is a JVM-wide singleton started once; schema/seed are applied by Spring's
 * sql.init on every context boot, and tests clean the tables they use.
 */
@SpringBootTest
public abstract class AbstractPgTest {

    private static volatile EmbeddedPostgres pg;
    private static volatile String jdbcUrl;

    static {
        startPostgres();
    }

    private static synchronized void startPostgres() {
        String external = System.getenv("POSTGRES_JDBC_URL");
        if (external != null && !external.isBlank()) {
            jdbcUrl = external;
            return;
        }
        if (pg != null) {
            return;
        }
        try {
            Path dataDir = Files.createTempDirectory("packmeter-pg-");
            pg = EmbeddedPostgres.builder()
                    .setDataDirectory(dataDir.toFile())
                    .setServerConfig("timezone", "UTC")
                    .setServerConfig("max_connections", "200")
                    .start();
            jdbcUrl = "jdbc:postgresql://localhost:" + pg.getPort() + "/postgres";
            // Create the application database inside the cluster.
            try (java.sql.Connection c = pg.getPostgresDatabase().getConnection();
                 java.sql.Statement st = c.createStatement()) {
                st.execute("CREATE DATABASE packmeter");
            }
            jdbcUrl = "jdbc:postgresql://localhost:" + pg.getPort() + "/packmeter";
        } catch (IOException | java.sql.SQLException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> jdbcUrl);
        registry.add("spring.datasource.username", () -> {
            String u = System.getenv("POSTGRES_USER");
            return u != null && !u.isBlank() ? u : "postgres";
        });
        registry.add("spring.datasource.password", () -> {
            String p = System.getenv("POSTGRES_PASSWORD");
            return p != null ? p : "postgres";
        });
        // Long default TTL so the scheduler never reaps a test's freeze mid-test;
        // timeout tests pass explicit short expiries. The sweeper still runs every 500ms.
        registry.add("billing.freeze-ttl-seconds", () -> "60");
        registry.add("billing.auto-release.fixed-delay-ms", () -> "500");
    }
}
