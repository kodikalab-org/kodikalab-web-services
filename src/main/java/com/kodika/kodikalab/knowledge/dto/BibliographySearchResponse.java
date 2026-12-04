package com.kodika.kodikalab.knowledge.dto;

import java.util.List;

/**
 * Búsqueda de bibliografía para un reto. Las coincidencias directas ({@code direct}) y las sugerencias de temas
 * relacionados ({@code related}) van separadas; {@code message} aclara cuando no hay coincidencia directa.
 */
public record BibliographySearchResponse(String query, BibliographySearchStatus status, List<Match> direct,
                                         List<Suggestion> related, String message) {
    public record Match(String documentId, String title, String source, List<String> topics, String difficulty) {
    }

    /** {@code reason} explica la relación con lo buscado y con el reto. */
    public record Suggestion(String documentId, String title, String source, List<String> topics, String difficulty,
                             String relatedTopic, String reason) {
    }
}
