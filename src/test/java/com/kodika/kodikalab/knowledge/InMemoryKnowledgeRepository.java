package com.kodika.kodikalab.knowledge;

import com.kodika.kodikalab.recommendations.CodeforcesTopicTags;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.ai.document.Document;

/**
 * Almacén en memoria para probar los servicios sin base de datos. La búsqueda semántica usa los embeddings falsos y
 * falla como el real cuando {@code embeddingsDown}; la de texto es por palabras y falla si {@code storeDown}.
 */
class InMemoryKnowledgeRepository implements KnowledgeRepository {
    final List<Document> chunks = new ArrayList<>();
    final List<String> operations = new ArrayList<>();
    final FakeEmbeddingModel embeddings = new FakeEmbeddingModel(64);
    boolean embeddingsDown;
    boolean storeDown;
    /** Cantidad de llamadas a {@code add} que funcionan antes de que la siguiente falle; -1 no falla nunca. */
    int addsBeforeFailure = -1;
    private int adds;

    private void requireStore() {
        if (storeDown) {
            throw new KnowledgeUnavailableException("store down");
        }
    }

    @Override
    public void add(List<Document> toAdd) {
        requireStore();
        if (embeddingsDown) {
            throw new KnowledgeUnavailableException("embeddings down");
        }
        if (addsBeforeFailure >= 0 && adds++ >= addsBeforeFailure) {
            throw new KnowledgeUnavailableException("fails midway");
        }
        operations.add("add:" + toAdd.size());
        chunks.addAll(toAdd);
    }

    @Override
    public void deleteByDocument(String documentId) {
        requireStore();
        operations.add("delete:" + documentId);
        chunks.removeIf(chunk -> documentId.equals(chunk.getMetadata().get(KnowledgeMetadata.DOCUMENT_ID)));
    }

    @Override
    public void deleteByDocumentExceptHash(String documentId, String contentHash) {
        requireStore();
        operations.add("replace:" + documentId);
        chunks.removeIf(chunk -> documentId.equals(chunk.getMetadata().get(KnowledgeMetadata.DOCUMENT_ID))
                && !contentHash.equals(chunk.getMetadata().get(KnowledgeMetadata.CONTENT_HASH)));
    }

    @Override
    public List<KnowledgeHit> vectorSearch(String query, KnowledgeFilter filter, int topK, double minScore) {
        requireStore();
        if (embeddingsDown) {
            throw new KnowledgeUnavailableException("embeddings down");
        }
        float[] wanted = embeddings.vector(query);
        List<KnowledgeHit> hits = new ArrayList<>();
        for (Document chunk : chunks) {
            if (!matches(chunk, filter)) {
                continue;
            }
            float[] have = embeddings.vector(chunk.getText());
            double score = 0;
            for (int i = 0; i < wanted.length; i++) {
                score += wanted[i] * have[i];
            }
            if (score >= minScore && (score > 0 || minScore == 0)) {
                hits.add(hit(chunk, score));
            }
        }
        hits.sort(Comparator.comparingDouble(KnowledgeHit::score).reversed());
        return hits.stream().limit(topK).toList();
    }

    @Override
    public List<KnowledgeHit> textSearch(String query, KnowledgeFilter filter, int limit) {
        requireStore();
        List<String> words = List.of(CodeforcesTopicTags.fold(query).split("[^a-z0-9]+"));
        List<KnowledgeHit> hits = new ArrayList<>();
        for (Document chunk : chunks) {
            String text = CodeforcesTopicTags.fold(chunk.getText());
            if (matches(chunk, filter) && words.stream().filter(word -> word.length() > 2).allMatch(text::contains)) {
                hits.add(hit(chunk, 0.5));
            }
        }
        return hits.stream().limit(limit).toList();
    }

    @Override
    public List<StoredDocument> listDocuments(KnowledgeType type) {
        requireStore();
        Map<String, StoredDocument> documents = new LinkedHashMap<>();
        for (Document chunk : chunks) {
            Map<String, Object> meta = chunk.getMetadata();
            if (!type.name().equals(meta.get(KnowledgeMetadata.TYPE))) {
                continue;
            }
            documents.merge((String) meta.get(KnowledgeMetadata.DOCUMENT_ID), stored(meta, 1),
                    (a, b) -> new StoredDocument(a.documentId(), a.type(), a.title(), a.source(), a.topics(),
                            a.difficulty(), a.chunks() + 1, a.uploadedBy(), a.uploadedByName(), a.createdAt(),
                            a.contentHash()));
        }
        return List.copyOf(documents.values());
    }

    @Override
    public Optional<StoredDocument> findDocument(String documentId) {
        requireStore();
        return java.util.Arrays.stream(KnowledgeType.values()).flatMap(type -> listDocuments(type).stream())
                .filter(document -> document.documentId().equals(documentId)).findFirst();
    }

    @Override
    public Optional<StoredDocument> findByHash(KnowledgeType type, String contentHash) {
        return listDocuments(type).stream().filter(document -> contentHash.equals(document.contentHash())).findFirst();
    }

    private static boolean matches(Document chunk, KnowledgeFilter filter) {
        Map<String, Object> meta = chunk.getMetadata();
        if (!filter.types().isEmpty() && filter.types().stream().noneMatch(type -> type.name().equals(meta.get("type")))) {
            return false;
        }
        if (!filter.topicKeys().isEmpty()
                && strings(meta.get(KnowledgeMetadata.TOPICS)).stream().noneMatch(filter.topicKeys()::contains)) {
            return false;
        }
        return filter.levels().isEmpty() || filter.levels().stream().anyMatch(level -> level.name().equals(meta.get("difficulty")));
    }

    private static KnowledgeHit hit(Document chunk, double score) {
        Map<String, Object> meta = chunk.getMetadata();
        return new KnowledgeHit((String) meta.get(KnowledgeMetadata.DOCUMENT_ID),
                KnowledgeType.valueOf((String) meta.get(KnowledgeMetadata.TYPE)), (String) meta.get(KnowledgeMetadata.TITLE),
                (String) meta.get(KnowledgeMetadata.SOURCE), strings(meta.get(KnowledgeMetadata.TOPIC_LABELS)),
                strings(meta.get(KnowledgeMetadata.TOPICS)), level(meta), (Integer) meta.get(KnowledgeMetadata.PAGE),
                (Integer) meta.get(KnowledgeMetadata.CHUNK_INDEX), chunk.getText(), score);
    }

    private static StoredDocument stored(Map<String, Object> meta, int count) {
        Object by = meta.get(KnowledgeMetadata.UPLOADED_BY);
        Object created = meta.get(KnowledgeMetadata.CREATED_AT);
        return new StoredDocument((String) meta.get(KnowledgeMetadata.DOCUMENT_ID),
                KnowledgeType.valueOf((String) meta.get(KnowledgeMetadata.TYPE)), (String) meta.get(KnowledgeMetadata.TITLE),
                (String) meta.get(KnowledgeMetadata.SOURCE), strings(meta.get(KnowledgeMetadata.TOPIC_LABELS)), level(meta),
                count, by == null ? null : ((Number) by).intValue(), (String) meta.get(KnowledgeMetadata.UPLOADED_BY_NAME),
                created == null ? null : OffsetDateTime.parse(created.toString()),
                (String) meta.get(KnowledgeMetadata.CONTENT_HASH));
    }

    private static DifficultyLevel level(Map<String, Object> meta) {
        Object value = meta.get(KnowledgeMetadata.DIFFICULTY);
        return value == null ? null : DifficultyLevel.valueOf(value.toString());
    }

    @SuppressWarnings("unchecked")
    private static List<String> strings(Object value) {
        return value == null ? List.of() : (List<String>) value;
    }
}
