package com.kodika.kodikalab.knowledge;

import com.kodika.kodikalab.common.exception.ServiceUnavailableException;

/**
 * La base de conocimiento no puede usarse ahora (sin proveedor de embeddings, tabla o extensión pgvector ausentes, base
 * caída). Se responde 503 con el código {@value #CODE}.
 */
public class KnowledgeUnavailableException extends ServiceUnavailableException {
    public static final String CODE = "KNOWLEDGE_UNAVAILABLE";

    public KnowledgeUnavailableException(String message) {
        super(message);
    }

    public KnowledgeUnavailableException(String message, Throwable cause) {
        super(message);
        initCause(cause);
    }
}
