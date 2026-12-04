package com.kodika.kodikalab.assignments.dto;

/** Enlace de bibliografía a agregar. {@code documentId} es opcional: el recurso de la biblioteca del que sale. */
public record BibliographyRequest(String title, String url, String documentId) {
}
