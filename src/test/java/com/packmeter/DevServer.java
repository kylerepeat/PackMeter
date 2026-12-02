package com.packmeter;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.springframework.boot.SpringApplication;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Development launcher for machines without Docker.
 *
 * Starts a real PostgreSQL process (Zonky embedded, test classpath) and then boots
 * the Spring application against it, so the UI and APIs are fully usable with one
 * command:
 *
 *   mvn test-compile exec:java -Dexec.mainClass=com.packmeter.DevServer \
 *       -Dexec.classpathScope=test
 *
 * For production-like usage run PostgreSQL via docker-compose and use
 * PackMeterApplication directly (mvn spring-boot:run).
 */
public final class DevServer {

    private DevServer() {
    }

    public static void main(String[] args) throws Exception {
        Path dataDir = Files.createTempDirectory("packmeter-dev-pg-");
        EmbeddedPostgres pg = EmbeddedPostgres.builder()
                .setDataDirectory(dataDir.toFile())
                .setServerConfig("timezone", "UTC")
                .setServerConfig("max_connections", "200")
                .start();

        try (var conn = pg.getPostgresDatabase().getConnection();
             var st = conn.createStatement()) {
            st.execute("CREATE DATABASE packmeter");
        }
        String jdbcUrl = "jdbc:postgresql://localhost:" + pg.getPort() + "/packmeter";
        System.out.println("[DevServer] embedded PostgreSQL ready on port " + pg.getPort());

        // The application.yml datasource URL uses ${POSTGRES_JDBC_URL:default} placeholders;
        // system properties outrank the in-file defaults, so this redirects the pool here.
        System.setProperty("POSTGRES_JDBC_URL", jdbcUrl);
        System.setProperty("POSTGRES_USER", "postgres");
        System.setProperty("POSTGRES_PASSWORD", "postgres");

        SpringApplication app = new SpringApplication(PackMeterApplication.class);
        app.run(args);
    }
}
