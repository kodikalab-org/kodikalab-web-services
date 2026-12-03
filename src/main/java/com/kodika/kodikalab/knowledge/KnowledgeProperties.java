package com.kodika.kodikalab.knowledge;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Parámetros de la base de conocimiento ({@code kodikalab.knowledge.*}).
 *
 * @param dimensions       tamaño de los vectores; la tabla y el modelo de embeddings deben coincidir
 * @param tableName        tabla de PgVectorStore (extensión aprobada del ERD)
 * @param schemaName       esquema de la tabla; las pruebas con base compartida usan uno propio
 * @param initializeSchema si PgVectorStore crea la extensión, la tabla y el índice (desarrollo y pruebas); en
 *                         producción los crea {@code docs/sdd/assets/migracion_conocimiento_rag.sql}
 * @param minSimilarity    similitud coseno mínima para considerar pertinente un fragmento en una búsqueda libre
 * @param levelWindow      cuántos niveles de distancia admite un recurso que cubre directamente un problema
 * @param maxChunks        tope de fragmentos de un PDF: evita pagar embeddings de un libro entero sin querer
 * @param maxPages         tope de páginas de un PDF; se comprueba antes de extraer ningún texto
 * @param faq              indexación de las preguntas frecuentes ({@code faq.index-on-startup}; las pruebas la apagan)
 */
@ConfigurationProperties("kodikalab.knowledge")
public record KnowledgeProperties(@DefaultValue("512") int dimensions,
                                  @DefaultValue("fragmento_conocimiento") String tableName,
                                  @DefaultValue("public") String schemaName,
                                  @DefaultValue("true") boolean initializeSchema,
                                  @DefaultValue("0.35") double minSimilarity,
                                  @DefaultValue("1") int levelWindow,
                                  @DefaultValue("3000") int maxChunks,
                                  @DefaultValue("300") int maxPages,
                                  @DefaultValue Faq faq) {
    public record Faq(@DefaultValue("true") boolean indexOnStartup) {
    }

    public KnowledgeProperties {
        if (dimensions < 2) {
            throw new IllegalArgumentException("kodikalab.knowledge.dimensions must be at least 2");
        }
        if (tableName == null || !tableName.matches("[a-z_][a-z0-9_]*")) {
            throw new IllegalArgumentException("kodikalab.knowledge.table-name must be a plain lower-case identifier");
        }
        if (schemaName == null || !schemaName.matches("[a-z_][a-z0-9_]*")) {
            throw new IllegalArgumentException("kodikalab.knowledge.schema-name must be a plain lower-case identifier");
        }
    }
}
