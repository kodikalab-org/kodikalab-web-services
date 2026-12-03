-- Conocimiento del asistente (RAG): preguntas frecuentes de la plataforma y recursos académicos en PDF.
-- Extensión aprobada del ERD: una sola tabla vectorial, fragmento_conocimiento, administrada por Spring AI PgVectorStore.
-- Las columnas (id, content, metadata, embedding) son las que PgVectorStore crea y usa: no se renombran. En metadata
-- (json) cada fragmento guarda: type (FAQ | RECURSO), documentId, title, source, topics, topicLabels, difficulty (nivel),
-- page, chunkIndex, uploadedBy, uploadedByName, contentHash y createdAt.
-- Dimensión 512 = kodikalab.knowledge.dimensions (Cohere embed-v4.0 pedido a 512 dimensiones). Si se cambia, hay que
-- recrear la tabla y reindexar: los vectores de distinta dimensión o de otro modelo no son comparables.
-- Idempotente. En desarrollo y pruebas la crea PgVectorStore (initialize-schema); en producción se aplica este script.

CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS hstore;
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

CREATE TABLE IF NOT EXISTS fragmento_conocimiento (
    id uuid DEFAULT uuid_generate_v4() PRIMARY KEY,
    content text,
    metadata json,
    embedding vector(512)
);

-- Búsqueda semántica por distancia coseno (la misma definición que crea PgVectorStore).
CREATE INDEX IF NOT EXISTS fragmento_conocimiento_index ON fragmento_conocimiento USING hnsw (embedding vector_cosine_ops);

-- Búsqueda de texto en español cuando el proveedor de embeddings no está disponible.
CREATE INDEX IF NOT EXISTS idx_fragmento_conocimiento_texto
    ON fragmento_conocimiento USING gin (to_tsvector('spanish', content));

-- Listar y borrar por documento.
CREATE INDEX IF NOT EXISTS idx_fragmento_conocimiento_documento
    ON fragmento_conocimiento ((metadata->>'documentId'));
