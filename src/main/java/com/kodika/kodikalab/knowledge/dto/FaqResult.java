package com.kodika.kodikalab.knowledge.dto;

/** Una entrada de las preguntas frecuentes: la pregunta (título) y su respuesta. */
public record FaqResult(String question, String answer, String source, double score) {
}
