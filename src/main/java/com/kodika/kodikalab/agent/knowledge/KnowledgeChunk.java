package com.kodika.kodikalab.agent.knowledge;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "knowledge_chunk", indexes = {
        @Index(name = "idx_knowledge_chunk_source", columnList = "source"),
        @Index(name = "idx_knowledge_chunk_title", columnList = "title")
})
@Getter
@Setter
public class KnowledgeChunk {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "source", nullable = false, length = 400)
    private String source;

    @Column(name = "title", nullable = false, length = 200)
    private String title;

    @Column(name = "page_number")
    private Integer page;

    @Column(name = "chunk_index", nullable = false)
    private Integer chunkIndex;

    @Column(name = "content", nullable = false, columnDefinition = "text")
    private String content;

    /**
     * Embedding pgvector. No se mapea como tipo Java nativo aquí para evitar dependencia dura del dialecto;
     * se escribe/lee por consultas nativas en KnowledgeChunkRepository.
     */
    @Column(name = "embedding", insertable = false, updatable = false, columnDefinition = "vector(1536)")
    private String embedding;

    @Column(name = "created_at", nullable = false, columnDefinition = "timestamp with time zone")
    private OffsetDateTime createdAt;
}
