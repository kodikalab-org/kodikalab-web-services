package com.kodika.kodikalab.knowledge;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * {@link PgVectorStore} sobre {@code fragmento_conocimiento}, creado en el primer uso. Crearlo exige la extensión
 * pgvector (y, en desarrollo, crear la tabla): si eso falla la aplicación arranca igual y el conocimiento queda no
 * disponible hasta que el almacén se pueda crear, en lugar de impedir el arranque.
 */
@Component
public class LazyKnowledgeVectorStore implements VectorStore {
    private static final Logger log = LoggerFactory.getLogger(LazyKnowledgeVectorStore.class);

    private final JdbcTemplate jdbc;
    private final KnowledgeProperties properties;
    private final ObjectProvider<EmbeddingModel> embeddingModels;
    private volatile PgVectorStore store;

    public LazyKnowledgeVectorStore(JdbcTemplate jdbc, KnowledgeProperties properties,
                                    ObjectProvider<EmbeddingModel> embeddingModels) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.embeddingModels = embeddingModels;
    }

    /** Crea el almacén (y, en desarrollo, la tabla) si aún no existe; antes de consultar la tabla por JDBC. */
    void ensureReady() {
        store();
    }

    private PgVectorStore store() {
        PgVectorStore current = store;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (store == null) {
                try {
                    PgVectorStore created = PgVectorStore.builder(jdbc,
                                    new DimensionAdjustingEmbeddingModel(embeddingModels::getIfAvailable,
                                            properties.dimensions()))
                            .schemaName(properties.schemaName())
                            .vectorTableName(properties.tableName())
                            .dimensions(properties.dimensions())
                            .distanceType(PgVectorStore.PgDistanceType.COSINE_DISTANCE)
                            .indexType(PgVectorStore.PgIndexType.HNSW)
                            .initializeSchema(properties.initializeSchema())
                            .build();
                    created.afterPropertiesSet();
                    store = created;
                } catch (RuntimeException e) {
                    log.warn("La base de conocimiento no está disponible: {}", e.getClass().getSimpleName());
                    throw new KnowledgeUnavailableException("La base de conocimiento no está disponible", e);
                }
            }
            return store;
        }
    }

    @Override
    public void add(List<Document> documents) {
        store().add(documents);
    }

    @Override
    public void delete(List<String> idList) {
        store().delete(idList);
    }

    @Override
    public void delete(Filter.Expression filterExpression) {
        store().delete(filterExpression);
    }

    @Override
    public List<Document> similaritySearch(SearchRequest request) {
        return store().similaritySearch(request);
    }

    @Override
    public List<Document> similaritySearch(String query) {
        return store().similaritySearch(query);
    }
}
