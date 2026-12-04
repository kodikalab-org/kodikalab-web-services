package com.kodika.kodikalab.competitions.bibliography.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Un enlace de bibliografía de un problema asignado; {@code documentId} solo si salió de la biblioteca. */
public record BibliographyEntry(Integer id, Integer competitionProblemId, String title, String url, UUID documentId,
                                OffsetDateTime createdAt) {
}
