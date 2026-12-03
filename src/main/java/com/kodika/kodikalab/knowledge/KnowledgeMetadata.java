package com.kodika.kodikalab.knowledge;

/** Claves del JSON {@code metadata} de cada fragmento de {@code fragmento_conocimiento}. */
public final class KnowledgeMetadata {
    /** FAQ o RECURSO. */
    public static final String TYPE = "type";
    /** UUID del documento al que pertenece el fragmento. */
    public static final String DOCUMENT_ID = "documentId";
    public static final String TITLE = "title";
    /** Nombre del archivo (RECURSO) o del archivo Markdown (FAQ). */
    public static final String SOURCE = "source";
    /** Claves normalizadas de los temas (etiqueta de Codeforces o nombre sin tildes), para filtrar. */
    public static final String TOPICS = "topics";
    /** Nombres de los temas como los escribió el coach, para mostrar. */
    public static final String TOPIC_LABELS = "topicLabels";
    /** Nivel (PRINCIPIANTE, INTERMEDIO o AVANZADO); ver {@link DifficultyLevel}. */
    public static final String DIFFICULTY = "difficulty";
    public static final String PAGE = "page";
    public static final String CHUNK_INDEX = "chunkIndex";
    /** Id del usuario que subió el documento (solo RECURSO). */
    public static final String UPLOADED_BY = "uploadedBy";
    public static final String UPLOADED_BY_NAME = "uploadedByName";
    /** SHA-256 del contenido del archivo: evita reingestar lo mismo y detecta cambios en las FAQ. */
    public static final String CONTENT_HASH = "contentHash";
    public static final String CREATED_AT = "createdAt";

    private KnowledgeMetadata() {
    }
}
