package com.kodika.kodikalab.knowledge.dto;

import java.util.List;

/** Un recurso de un tema relacionado: no es una coincidencia directa, y explica por qué se propone. */
public record RelatedResource(String documentId, String title, String source, List<String> topics, String difficulty,
                              Integer page, String snippet, double score, String relatedTopic, String reason) {
}
