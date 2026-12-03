package com.kodika.kodikalab.knowledge;

import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Almacén real: escritura y búsqueda semántica con Spring AI {@link VectorStore} (PgVectorStore) y consultas JDBC para
 * la búsqueda de texto, el listado y el borrado. Nunca se carga la tabla completa: toda lectura filtra y limita en SQL.
 * Las columnas son las que crea PgVectorStore: {@code id uuid, content text, metadata json, embedding vector(N)}.
 */
@Repository
public class PgKnowledgeRepository implements KnowledgeRepository {
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final LazyKnowledgeVectorStore store;
    private final JdbcTemplate jdbc;
    private final String table;
    private final ObjectMapper json = new ObjectMapper();

    public PgKnowledgeRepository(LazyKnowledgeVectorStore store, JdbcTemplate jdbc, KnowledgeProperties properties) {
        this.store = store;
        this.jdbc = jdbc;
        this.table = properties.schemaName() + "." + properties.tableName();
    }

    @Override
    public void add(List<Document> chunks) {
        guard(() -> store.add(chunks));
    }

    @Override
    public void deleteByDocument(String documentId) {
        guard(() -> store.delete(new FilterExpressionBuilder().eq(KnowledgeMetadata.DOCUMENT_ID, documentId).build()));
    }

    @Override
    public void deleteByDocumentExceptHash(String documentId, String contentHash) {
        FilterExpressionBuilder b = new FilterExpressionBuilder();
        guard(() -> store.delete(b.and(b.eq(KnowledgeMetadata.DOCUMENT_ID, documentId),
                b.ne(KnowledgeMetadata.CONTENT_HASH, contentHash)).build()));
    }

    @Override
    public List<KnowledgeHit> vectorSearch(String query, KnowledgeFilter filter, int topK, double minScore) {
        SearchRequest.Builder request = SearchRequest.builder().query(query).topK(topK)
                .similarityThreshold(Math.max(0.0, minScore));
        Filter.Expression expression = expression(filter);
        if (expression != null) {
            request.filterExpression(expression);
        }
        List<Document> found = guard(() -> store.similaritySearch(request.build()));
        List<KnowledgeHit> hits = new ArrayList<>();
        for (Document document : found) {
            hits.add(hit(document.getMetadata(), document.getText(), document.getScore() == null ? 0 : document.getScore()));
        }
        return hits;
    }

    private static Filter.Expression expression(KnowledgeFilter filter) {
        FilterExpressionBuilder b = new FilterExpressionBuilder();
        List<FilterExpressionBuilder.Op> parts = new ArrayList<>();
        if (!filter.types().isEmpty()) {
            parts.add(b.in(KnowledgeMetadata.TYPE, filter.types().stream().map(Enum::name).toArray()));
        }
        if (!filter.topicKeys().isEmpty()) {
            parts.add(b.in(KnowledgeMetadata.TOPICS, filter.topicKeys().toArray()));
        }
        if (!filter.levels().isEmpty()) {
            parts.add(b.in(KnowledgeMetadata.DIFFICULTY, filter.levels().stream().map(Enum::name).toArray()));
        }
        if (parts.isEmpty()) {
            return null;
        }
        FilterExpressionBuilder.Op all = parts.get(0);
        for (int i = 1; i < parts.size(); i++) {
            all = b.and(all, parts.get(i));
        }
        return all.build();
    }

    @Override
    public List<KnowledgeHit> textSearch(String query, KnowledgeFilter filter, int limit) {
        List<Object> params = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT content, metadata::text AS metadata, ts_rank(to_tsvector('spanish', content), q) AS rank "
                + "FROM " + table + ", plainto_tsquery('spanish', ?) q WHERE to_tsvector('spanish', content) @@ q");
        params.add(query);
        if (!filter.types().isEmpty()) {
            sql.append(" AND metadata->>'type' IN (").append("?,".repeat(filter.types().size() - 1)).append("?)");
            filter.types().forEach(type -> params.add(type.name()));
        }
        if (!filter.topicKeys().isEmpty()) {
            sql.append(" AND jsonb_exists_any(metadata::jsonb->'topics', ?)");
            params.add(filter.topicKeys().toArray(String[]::new));
        }
        if (!filter.levels().isEmpty()) {
            sql.append(" AND metadata->>'difficulty' IN (").append("?,".repeat(filter.levels().size() - 1)).append("?)");
            filter.levels().forEach(level -> params.add(level.name()));
        }
        sql.append(" ORDER BY rank DESC LIMIT ?");
        params.add(limit);
        store.ensureReady();
        return guard(() -> jdbc.query(sql.toString(), ps -> bind(ps, params), (rs, row) -> {
            double rank = rs.getDouble("rank");
            return hit(parse(rs.getString("metadata")), rs.getString("content"), Math.min(1.0, rank));
        }));
    }

    @Override
    public List<StoredDocument> listDocuments(KnowledgeType type) {
        return documents("WHERE metadata->>'type' = ?", type.name());
    }

    @Override
    public Optional<StoredDocument> findDocument(String documentId) {
        return documents("WHERE metadata->>'documentId' = ?", documentId).stream().findFirst();
    }

    @Override
    public Optional<StoredDocument> findByHash(KnowledgeType type, String contentHash) {
        return documents("WHERE metadata->>'type' = ? AND metadata->>'contentHash' = ?", type.name(), contentHash)
                .stream().findFirst();
    }

    /** Un documento por fila: el primer fragmento aporta los datos y la ventana cuenta los fragmentos. */
    private List<StoredDocument> documents(String where, Object... args) {
        String sql = "SELECT * FROM (SELECT DISTINCT ON (metadata->>'documentId') metadata::text AS metadata, "
                + "count(*) OVER (PARTITION BY metadata->>'documentId') AS chunks FROM " + table + " " + where
                + " ORDER BY metadata->>'documentId', (metadata->>'chunkIndex')::int) d ORDER BY metadata::jsonb->>'createdAt' DESC";
        store.ensureReady();
        return guard(() -> jdbc.query(sql, (rs, row) -> {
            Map<String, Object> meta = parse(rs.getString("metadata"));
            return new StoredDocument(text(meta, KnowledgeMetadata.DOCUMENT_ID),
                    KnowledgeType.valueOf(text(meta, KnowledgeMetadata.TYPE)), text(meta, KnowledgeMetadata.TITLE),
                    text(meta, KnowledgeMetadata.SOURCE), strings(meta.get(KnowledgeMetadata.TOPIC_LABELS)),
                    level(meta.get(KnowledgeMetadata.DIFFICULTY)), rs.getInt("chunks"),
                    integer(meta.get(KnowledgeMetadata.UPLOADED_BY)), text(meta, KnowledgeMetadata.UPLOADED_BY_NAME),
                    meta.get(KnowledgeMetadata.CREATED_AT) == null ? null
                            : OffsetDateTime.parse(text(meta, KnowledgeMetadata.CREATED_AT)),
                    text(meta, KnowledgeMetadata.CONTENT_HASH));
        }, args));
    }

    private static void bind(PreparedStatement ps, List<Object> params) throws SQLException {
        for (int i = 0; i < params.size(); i++) {
            Object value = params.get(i);
            if (value instanceof String[] values) {
                Array array = ps.getConnection().createArrayOf("text", values);
                ps.setArray(i + 1, array);
            } else {
                ps.setObject(i + 1, value);
            }
        }
    }

    private Map<String, Object> parse(String value) {
        return json.readValue(value, MAP);
    }

    private static KnowledgeHit hit(Map<String, Object> meta, String content, double score) {
        return new KnowledgeHit(text(meta, KnowledgeMetadata.DOCUMENT_ID),
                KnowledgeType.valueOf(text(meta, KnowledgeMetadata.TYPE)), text(meta, KnowledgeMetadata.TITLE),
                text(meta, KnowledgeMetadata.SOURCE), strings(meta.get(KnowledgeMetadata.TOPIC_LABELS)),
                strings(meta.get(KnowledgeMetadata.TOPICS)), level(meta.get(KnowledgeMetadata.DIFFICULTY)),
                integer(meta.get(KnowledgeMetadata.PAGE)), integer(meta.get(KnowledgeMetadata.CHUNK_INDEX)), content,
                score);
    }

    private static String text(Map<String, Object> meta, String key) {
        Object value = meta.get(key);
        return value == null ? null : value.toString();
    }

    private static Integer integer(Object value) {
        return value instanceof Number number ? Integer.valueOf(number.intValue()) : null;
    }

    private static DifficultyLevel level(Object value) {
        return value == null ? null : DifficultyLevel.parse(value.toString()).orElse(null);
    }

    private static List<String> strings(Object value) {
        return value instanceof List<?> list ? list.stream().map(String::valueOf).toList() : List.of();
    }

    private static <T> T guard(java.util.function.Supplier<T> action) {
        try {
            return action.get();
        } catch (KnowledgeUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new KnowledgeUnavailableException("La base de conocimiento no pudo consultarse", e);
        }
    }

    private static void guard(Runnable action) {
        guard(() -> {
            action.run();
            return null;
        });
    }
}
