package com.kodika.kodikalab.knowledge;

import java.time.OffsetDateTime;
import java.util.List;

/** Un documento indexado (todos sus fragmentos agrupados). */
public record StoredDocument(String documentId, KnowledgeType type, String title, String source, List<String> topics,
                             DifficultyLevel difficulty, int chunks, Integer uploadedBy, String uploadedByName,
                             OffsetDateTime createdAt, String contentHash) {
    public StoredDocument {
        topics = topics == null ? List.of() : List.copyOf(topics);
    }
}
