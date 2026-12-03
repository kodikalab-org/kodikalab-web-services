package com.kodika.kodikalab.knowledge;

import java.util.List;

/** Restricciones de una búsqueda; los campos vacíos o {@code null} no restringen. */
public record KnowledgeFilter(List<KnowledgeType> types, List<String> topicKeys, List<DifficultyLevel> levels) {
    public KnowledgeFilter {
        types = types == null ? List.of() : List.copyOf(types);
        topicKeys = topicKeys == null ? List.of() : List.copyOf(topicKeys);
        levels = levels == null ? List.of() : List.copyOf(levels);
    }

    public static KnowledgeFilter of(KnowledgeType type) {
        return new KnowledgeFilter(List.of(type), List.of(), List.of());
    }
}
