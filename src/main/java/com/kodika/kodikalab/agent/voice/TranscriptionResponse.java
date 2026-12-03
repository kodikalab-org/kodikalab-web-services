package com.kodika.kodikalab.agent.voice;

/** Respuesta de {@code POST /agent/transcribe}. {@code durationMs} es null si el proveedor no la informa. */
public record TranscriptionResponse(String transcript, String language, Long durationMs) {
}
