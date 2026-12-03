package com.kodika.kodikalab.knowledge;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;

/**
 * {@code migracion_conocimiento_rag.sql} deja exactamente la tabla que PgVectorStore crea con su configuración
 * (nombre, dimensión, coseno, HNSW): mismas columnas, tipos, nulos, valores por defecto, clave primaria e índice
 * vectorial. Opt-in: requiere {@code KNOWLEDGE_TEST_DB_URL} y pgvector instalado.
 */
@EnabledIfEnvironmentVariable(named = KnowledgeTestDatabase.ENV, matches = ".+")
class KnowledgeMigrationIntegrationTests {
    private static final String COLUMNS = """
            SELECT column_name, data_type, udt_name, is_nullable, column_default, ordinal_position
            FROM information_schema.columns WHERE table_schema = ? AND table_name = 'fragmento_conocimiento'
            ORDER BY ordinal_position""";

    @Test
    void theMigrationCreatesTheSameTablePgVectorStoreCreates() throws Exception {
        try (KnowledgeTestDatabase db = new KnowledgeTestDatabase()) {
            db.jdbc.execute("CREATE SCHEMA generated");
            db.jdbc.execute("CREATE SCHEMA migrated");

            PgVectorStore.builder(db.jdbc, new FakeEmbeddingModel(512)).schemaName("generated")
                    .vectorTableName("fragmento_conocimiento").dimensions(512)
                    .distanceType(PgVectorStore.PgDistanceType.COSINE_DISTANCE)
                    .indexType(PgVectorStore.PgIndexType.HNSW).initializeSchema(true).build().afterPropertiesSet();

            String script = Files.readString(Path.of("docs/sdd/assets/migracion_conocimiento_rag.sql"));
            try (var connection = db.dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.execute("SET search_path TO migrated, public");
                statement.execute(script);
                statement.execute(script); // idempotente
            }

            List<Map<String, Object>> generated = db.jdbc.queryForList(COLUMNS, "generated");
            List<Map<String, Object>> migrated = db.jdbc.queryForList(COLUMNS, "migrated");
            assertThat(generated).extracting(row -> row.get("column_name"))
                    .containsExactly("id", "content", "metadata", "embedding");
            assertThat(migrated).isEqualTo(generated);

            assertThat(db.jdbc.queryForObject("""
                    SELECT format_type(a.atttypid, a.atttypmod) FROM pg_attribute a
                    WHERE a.attrelid = 'migrated.fragmento_conocimiento'::regclass AND a.attname = 'embedding'""",
                    String.class)).isEqualTo("vector(512)");
            assertThat(definition(db, "generated", "fragmento_conocimiento_index"))
                    .isEqualTo(definition(db, "migrated", "fragmento_conocimiento_index"))
                    .contains("USING hnsw", "vector_cosine_ops");
            assertThat(db.jdbc.queryForList("""
                    SELECT a.attname FROM pg_index i JOIN pg_attribute a
                      ON a.attrelid = i.indrelid AND a.attnum = ANY (i.indkey)
                    WHERE i.indrelid = ?::regclass AND i.indisprimary""", String.class,
                    "migrated.fragmento_conocimiento")).containsExactly("id");
            assertThat(db.jdbc.queryForList("SELECT indexname FROM pg_indexes WHERE schemaname = 'migrated'",
                    String.class)).contains("idx_fragmento_conocimiento_texto", "idx_fragmento_conocimiento_documento");
        }
    }

    /** Definición del índice sin el nombre del esquema, para compararla entre esquemas. */
    private static String definition(KnowledgeTestDatabase db, String schema, String index) {
        String sql = db.jdbc.queryForObject("SELECT indexdef FROM pg_indexes WHERE schemaname = ? AND indexname = ?",
                String.class, schema, index);
        return sql.replace(schema + ".", "");
    }
}
