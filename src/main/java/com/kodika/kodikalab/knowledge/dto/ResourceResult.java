package com.kodika.kodikalab.knowledge.dto;

import java.util.List;

/** Un recurso académico hallado. {@code difficulty} es PRINCIPIANTE, INTERMEDIO o AVANZADO; {@code snippet} puede ir vacío. */
public record ResourceResult(String documentId, String title, String source, List<String> topics, String difficulty,
                             Integer page, String snippet, double score) {
}
