package com.kodika.kodikalab.knowledge;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Base de datos desechable para las pruebas opt-in del conocimiento ({@code KNOWLEDGE_TEST_DB_URL}, con usuario y
 * contraseña en {@code KNOWLEDGE_TEST_DB_USER} y {@code KNOWLEDGE_TEST_DB_PASSWORD}): se crea al empezar y se elimina
 * al terminar. El servidor necesita la extensión pgvector instalada.
 */
final class KnowledgeTestDatabase implements AutoCloseable {
    static final String ENV = "KNOWLEDGE_TEST_DB_URL";
    private static final String BASE = System.getenv(ENV);
    private static final String USER = System.getenv().getOrDefault("KNOWLEDGE_TEST_DB_USER", "postgres");
    private static final String PASSWORD = System.getenv().getOrDefault("KNOWLEDGE_TEST_DB_PASSWORD", "");

    private final String name = "kl_rag_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    final String url = BASE.substring(0, BASE.lastIndexOf('/') + 1) + name;
    final DriverManagerDataSource dataSource = new DriverManagerDataSource(url, USER, PASSWORD);
    final JdbcTemplate jdbc = new JdbcTemplate(dataSource);

    KnowledgeTestDatabase() throws SQLException {
        try (Connection connection = DriverManager.getConnection(BASE, USER, PASSWORD);
             var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + name);
        }
    }

    @Override
    public void close() throws SQLException {
        try (Connection connection = DriverManager.getConnection(BASE, USER, PASSWORD);
             var statement = connection.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS " + name + " WITH (FORCE)");
        }
    }
}
