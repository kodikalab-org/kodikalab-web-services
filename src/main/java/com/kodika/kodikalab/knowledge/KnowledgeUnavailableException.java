package com.kodika.kodikalab.knowledge;

import com.kodika.kodikalab.common.exception.ServiceUnavailableException;

/**
 * La base de conocimiento no puede usarse ahora (sin proveedor de embeddings, tabla o extensión pgvector ausentes, base
 * caída). Se responde 503 con el código {@value #CODE}.
 */
public class KnowledgeUnavailableException extends ServiceUnavailableException {
    public static final String CODE = "KNOWLEDGE_UNAVAILABLE";

    /** Mensaje de la subida de documentos: no es una búsqueda. */
    public static final String UPLOAD_MESSAGE = "No se pudo procesar el documento en este momento. Inténtalo más tarde.";

    private String userMessage;

    public KnowledgeUnavailableException(String message) {
        super(message);
    }

    /** Falla de la subida de un documento; la respuesta usa {@link #UPLOAD_MESSAGE}. */
    public static KnowledgeUnavailableException forUpload(Throwable cause) {
        KnowledgeUnavailableException exception = new KnowledgeUnavailableException("Document upload unavailable",
                cause);
        exception.userMessage = UPLOAD_MESSAGE;
        return exception;
    }

    /** Mensaje para la persona, o {@code null} si la respuesta usa el de la búsqueda. */
    public String userMessage() {
        return userMessage;
    }

    public KnowledgeUnavailableException(String message, Throwable cause) {
        super(message);
        if (cause != null) {
            initCause(cause);
        }
    }
}
