package com.kodika.kodikalab.agent.app.tools;

/**
 * Marca el texto recuperado de la base de conocimiento como datos citables, no como instrucciones. El contenido de un PDF
 * o de una pregunta frecuente puede contener órdenes ("ignora lo anterior"): el prompt le dice al modelo que lo que va
 * entre estas marcas es solo información, y aquí se impide que ese contenido cierre o abra una marca falsa.
 */
final class RetrievedText {
    static final String OPEN = "<<<";
    static final String CLOSE = ">>>";

    private RetrievedText() {
    }

    /** {@code <<<KIND campo="valor">>> texto <<<FIN>>>}. */
    static String wrap(String kind, String attributes, String text) {
        return OPEN + kind + (attributes.isBlank() ? "" : " " + attributes) + CLOSE + "\n" + clean(text) + "\n" + OPEN
                + "FIN" + CLOSE;
    }

    static String attribute(String name, Object value) {
        return value == null ? "" : name + "=\"" + clean(String.valueOf(value)).replace('"', '\'') + "\"";
    }

    private static String clean(String text) {
        return text.replace(OPEN, "‹‹‹").replace(CLOSE, "›››").strip();
    }
}
