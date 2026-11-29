package com.kodika.kodikalab.agent.app.navigation;

/** Lo único que devuelve el modelo al navegar: una clave de la lista, o {@code none}. */
public record NavigationDecision(String destination) {
}
