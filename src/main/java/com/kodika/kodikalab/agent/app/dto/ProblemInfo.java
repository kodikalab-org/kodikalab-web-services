package com.kodika.kodikalab.agent.app.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Tarjeta de un problema recomendado (US-16), con el motivo de la selección. {@code source} es {@code CATALOG} o
 * {@code CODEFORCES}; estos últimos no tienen {@code problemId} hasta importarlos. {@code stage} solo existe en un
 * plan de preparación para concursos: {@code WARMUP}, {@code LEVEL} o {@code CHALLENGE}.
 */
public record ProblemInfo(Integer problemId, String title, String url, String topic, String difficulty, String reason,
                          String source, @JsonInclude(JsonInclude.Include.NON_NULL) String stage) {

    public ProblemInfo(Integer problemId, String title, String url, String topic, String difficulty, String reason,
                       String source) {
        this(problemId, title, url, topic, difficulty, reason, source, null);
    }
}
