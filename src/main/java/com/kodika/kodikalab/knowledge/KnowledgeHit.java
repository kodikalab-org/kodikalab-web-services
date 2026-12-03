package com.kodika.kodikalab.knowledge;

import java.util.List;

/** Un fragmento recuperado con los datos de su documento. {@code score} va de 0 a 1 (más alto, más pertinente). */
public record KnowledgeHit(String documentId, KnowledgeType type, String title, String source, List<String> topics,
                           List<String> topicKeys, DifficultyLevel difficulty, Integer page, Integer chunkIndex,
                           String content, double score) {
    public KnowledgeHit {
        topics = topics == null ? List.of() : List.copyOf(topics);
        topicKeys = topicKeys == null ? List.of() : List.copyOf(topicKeys);
    }
}
