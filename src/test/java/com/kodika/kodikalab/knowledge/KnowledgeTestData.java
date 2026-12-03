package com.kodika.kodikalab.knowledge;

import com.kodika.kodikalab.recommendations.CodeforcesTopicTags;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.ai.document.Document;

/** Fragmentos de prueba. */
final class KnowledgeTestData {
    static final KnowledgeProperties PROPERTIES = properties(3000, 300);

    private KnowledgeTestData() {
    }

    static KnowledgeProperties properties(int maxChunks, int maxPages) {
        return new KnowledgeProperties(64, "fragmento_conocimiento", "public", true, 0.2, 1, maxChunks, maxPages,
                new KnowledgeProperties.Faq(true));
    }

    static Document resource(String documentId, String title, String text, DifficultyLevel level, String... topics) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put(KnowledgeMetadata.TYPE, "RECURSO");
        meta.put(KnowledgeMetadata.DOCUMENT_ID, documentId);
        meta.put(KnowledgeMetadata.TITLE, title);
        meta.put(KnowledgeMetadata.SOURCE, title + ".pdf");
        meta.put(KnowledgeMetadata.TOPICS, List.of(topics).stream().map(CodeforcesTopicTags::canonicalKey).toList());
        meta.put(KnowledgeMetadata.TOPIC_LABELS, List.of(topics));
        meta.put(KnowledgeMetadata.DIFFICULTY, level.name());
        meta.put(KnowledgeMetadata.PAGE, 3);
        meta.put(KnowledgeMetadata.CHUNK_INDEX, 0);
        meta.put(KnowledgeMetadata.UPLOADED_BY, 7);
        meta.put(KnowledgeMetadata.UPLOADED_BY_NAME, "Coach Uno");
        meta.put(KnowledgeMetadata.CONTENT_HASH, "hash-" + documentId);
        return Document.builder().id(documentId + "-" + text.hashCode()).text(text).metadata(meta).build();
    }

    static Document faq(String documentId, String question, String answer) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put(KnowledgeMetadata.TYPE, "FAQ");
        meta.put(KnowledgeMetadata.DOCUMENT_ID, documentId);
        meta.put(KnowledgeMetadata.TITLE, question);
        meta.put(KnowledgeMetadata.SOURCE, "faq/grupos.md");
        meta.put(KnowledgeMetadata.CHUNK_INDEX, 0);
        meta.put(KnowledgeMetadata.CONTENT_HASH, "h");
        return Document.builder().id(documentId + question.hashCode()).text("Pregunta: " + question + "\nRespuesta: " + answer)
                .metadata(meta).build();
    }
}
