package com.kodika.kodikalab.agent.app.dto;

import java.util.List;

/**
 * Selección que falta para preparar una acción. La interfaz dibuja los botones y, al pulsar uno, envía su
 * {@code message} como texto del chat. Elegir nunca ejecuta: la propuesta sigue requiriendo confirmación.
 */
public record ChoicesInfo(String prompt, List<Option> options) {
    public ChoicesInfo {
        options = List.copyOf(options);
    }

    public record Option(String label, String detail, String message) {
    }
}
