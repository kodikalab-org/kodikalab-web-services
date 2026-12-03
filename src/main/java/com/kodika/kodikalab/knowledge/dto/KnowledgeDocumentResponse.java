package com.kodika.kodikalab.knowledge.dto;

import java.time.OffsetDateTime;
import java.util.List;

/** Un documento del conocimiento. {@code ownedByMe} indica si lo subió la persona que consulta (puede eliminarlo). */
public record KnowledgeDocumentResponse(String documentId, String type, String title, String source,
                                        List<String> topics, String difficulty, int chunks, Uploader uploadedBy,
                                        OffsetDateTime createdAt, boolean ownedByMe) {
    public record Uploader(Integer id, String fullName) {
    }
}
