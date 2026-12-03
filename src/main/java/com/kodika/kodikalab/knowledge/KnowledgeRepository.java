package com.kodika.kodikalab.knowledge;

import java.util.List;
import java.util.Optional;
import org.springframework.ai.document.Document;

/**
 * Puerto de la base de conocimiento (una tabla de pgvector). Toda falla del almacén o del proveedor de embeddings se
 * informa como {@link KnowledgeUnavailableException}.
 */
public interface KnowledgeRepository {
    /** Calcula los embeddings y guarda los fragmentos; el cálculo ocurre antes de escribir, fuera de transacciones. */
    void add(List<Document> chunks);

    void deleteByDocument(String documentId);

    /** Borra los fragmentos del documento cuyo hash es distinto: reemplaza una versión anterior ya reemplazada. */
    void deleteByDocumentExceptHash(String documentId, String contentHash);

    /** Búsqueda semántica; descarta lo que quede por debajo de {@code minScore}. */
    List<KnowledgeHit> vectorSearch(String query, KnowledgeFilter filter, int topK, double minScore);

    /** Búsqueda de texto (PostgreSQL, español) sin embeddings: alternativa cuando el proveedor falla. */
    List<KnowledgeHit> textSearch(String query, KnowledgeFilter filter, int limit);

    List<StoredDocument> listDocuments(KnowledgeType type);

    Optional<StoredDocument> findDocument(String documentId);

    Optional<StoredDocument> findByHash(KnowledgeType type, String contentHash);
}
