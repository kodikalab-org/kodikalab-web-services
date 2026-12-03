package com.kodika.kodikalab.competitions;

import com.kodika.kodikalab.KodikalabApplication;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code migracion_acceso_concurso.sql} aplicada a una base que ya tiene el resto del esquema deja la tabla
 * {@code competencia_acceso} tal como la valida Hibernate ({@code ddl-auto=validate}, como en producción).
 * Opt-in: requiere {@code ERD_TEST_DB_URL}; crea y elimina su propia base de datos.
 */
@EnabledIfEnvironmentVariable(named = "ERD_TEST_DB_URL", matches = ".+")
class AccessMigrationIntegrationTests {
    private static final String BASE = System.getenv("ERD_TEST_DB_URL");
    private static final String USER = System.getenv().getOrDefault("ERD_TEST_DB_USER", "postgres");
    private static final String PASSWORD = System.getenv().getOrDefault("ERD_TEST_DB_PASSWORD", "");

    @Test
    void migrationScriptCreatesTheTableHibernateValidates() throws Exception {
        String database = "kl_mig_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String url = BASE.substring(0, BASE.lastIndexOf('/') + 1) + database;
        try (Connection connection = DriverManager.getConnection(BASE, USER, PASSWORD);
             var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + database);
        }
        try {
            run(url, "create").close();
            try (Connection connection = DriverManager.getConnection(url, USER, PASSWORD);
                 var statement = connection.createStatement()) {
                statement.execute("DROP TABLE public.competencia_acceso");
                statement.execute(Files.readString(Path.of("docs/sdd/assets/migracion_acceso_concurso.sql")));
                List<String> columns = new ArrayList<>();
                var rows = statement.executeQuery("""
                        SELECT column_name || ':' || is_nullable FROM information_schema.columns
                        WHERE table_name = 'competencia_acceso' ORDER BY ordinal_position""");
                while (rows.next()) {
                    columns.add(rows.getString(1));
                }
                assertThat(columns).containsExactly("id:NO", "competencia_id:NO", "usuario_id:NO", "concedido_en:NO");
                List<String> constraints = new ArrayList<>();
                rows = statement.executeQuery("""
                        SELECT conname FROM pg_constraint WHERE conrelid = 'public.competencia_acceso'::regclass""");
                while (rows.next()) {
                    constraints.add(rows.getString(1));
                }
                assertThat(constraints).contains("uq_competencia_acceso", "fk_competencia_acceso_competencia",
                        "fk_competencia_acceso_usuario");
            }
            try (ConfigurableApplicationContext validated = run(url, "validate")) {
                assertThat(validated.isActive()).isTrue();
            }
        } finally {
            Thread.sleep(500);
            try (Connection connection = DriverManager.getConnection(BASE, USER, PASSWORD);
                 var statement = connection.createStatement()) {
                statement.execute("DROP DATABASE IF EXISTS " + database + " WITH (FORCE)");
            }
        }
    }

    private static ConfigurableApplicationContext run(String url, String ddlAuto) {
        return SpringApplication.run(KodikalabApplication.class, "--server.port=0", "--spring.datasource.url=" + url,
                "--spring.datasource.username=" + USER, "--spring.datasource.password=" + PASSWORD,
                "--spring.jpa.hibernate.ddl-auto=" + ddlAuto);
    }
}
