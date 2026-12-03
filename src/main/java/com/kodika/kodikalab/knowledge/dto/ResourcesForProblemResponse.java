package com.kodika.kodikalab.knowledge.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * Recursos para un problema asignado. {@code message} solo aparece cuando hay algo que aclarar (falta el tema o el
 * nivel del problema, o no hay coincidencias).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ResourcesForProblemResponse(ProblemContext problem, List<ResourceResult> direct,
                                          List<RelatedResource> related, ResourcesStatus status, String message) {
    /** {@code difficulty} es el nivel del problema o {@code null} si su rating no es numérico. */
    public record ProblemContext(String title, List<String> topics, String difficulty) {
    }
}
