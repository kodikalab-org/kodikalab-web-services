package com.kodika.kodikalab.knowledge;

import com.kodika.kodikalab.knowledge.FaqCatalog.FaqEntry;
import com.kodika.kodikalab.knowledge.FaqCatalog.FaqFile;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Component;

/**
 * Mantiene indexadas las preguntas frecuentes. Es idempotente por hash de contenido: un archivo sin cambios se omite,
 * uno modificado reemplaza sus fragmentos (primero se guardan los nuevos y luego se borran los antiguos, sin dejar el
 * documento vacío) y uno eliminado del repositorio pierde los suyos. Si no hay embeddings o base, no hace nada y lo
 * reintenta en el siguiente arranque o en la primera consulta de preguntas frecuentes pasados unos minutos.
 */
@Component
public class FaqIndexer {
    private static final Logger log = LoggerFactory.getLogger(FaqIndexer.class);
    private static final Duration RETRY_EVERY = Duration.ofMinutes(5);

    /** Resultado de una sincronización; {@code complete} es falso si el almacén no estaba disponible. */
    public record Result(int added, int replaced, int skipped, int removed, boolean complete) {
    }

    private final KnowledgeRepository repository;
    private final FaqCatalog catalog;
    private boolean pending = true;
    private Instant lastAttempt = Instant.MIN;

    public FaqIndexer(KnowledgeRepository repository, FaqCatalog catalog) {
        this.repository = repository;
        this.catalog = catalog;
    }

    public synchronized Result sync() {
        lastAttempt = Instant.now();
        int added = 0;
        int replaced = 0;
        int skipped = 0;
        int removed = 0;
        try {
            Map<String, String> existing = new HashMap<>();
            for (StoredDocument document : repository.listDocuments(KnowledgeType.FAQ)) {
                existing.put(document.documentId(), document.contentHash());
            }
            Set<String> current = new HashSet<>();
            for (FaqFile file : catalog.files()) {
                String documentId = documentId(file.name());
                current.add(documentId);
                String hash = ContentHash.sha256(file.content().replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8));
                if (hash.equals(existing.get(documentId))) {
                    skipped++;
                    continue;
                }
                List<Document> chunks = chunks(file, documentId, hash);
                if (chunks.isEmpty()) {
                    continue;
                }
                repository.add(chunks);
                repository.deleteByDocumentExceptHash(documentId, hash);
                if (existing.containsKey(documentId)) {
                    replaced++;
                } else {
                    added++;
                }
            }
            for (String documentId : existing.keySet()) {
                if (!current.contains(documentId)) {
                    repository.deleteByDocument(documentId);
                    removed++;
                }
            }
            pending = false;
            log.info("Preguntas frecuentes: {} nuevas, {} reemplazadas, {} sin cambios, {} eliminadas", added, replaced,
                    skipped, removed);
            return new Result(added, replaced, skipped, removed, true);
        } catch (KnowledgeUnavailableException e) {
            pending = true;
            log.info("Preguntas frecuentes sin indexar por ahora (conocimiento no disponible); se reintentará");
            return new Result(added, replaced, skipped, removed, false);
        }
    }

    /** Reintenta la sincronización si quedó pendiente y pasaron unos minutos desde el último intento. */
    public synchronized void retryIfPending() {
        if (pending && Duration.between(lastAttempt, Instant.now()).compareTo(RETRY_EVERY) >= 0) {
            sync();
        }
    }

    /** Identificador estable de un archivo de preguntas, para poder reemplazar sus fragmentos. */
    static String documentId(String fileName) {
        return UUID.nameUUIDFromBytes(("faq:" + fileName).getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static List<Document> chunks(FaqFile file, String documentId, String hash) {
        List<Document> chunks = new ArrayList<>();
        String createdAt = OffsetDateTime.now().toString();
        int index = 0;
        for (FaqEntry entry : file.entries()) {
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put(KnowledgeMetadata.TYPE, KnowledgeType.FAQ.name());
            metadata.put(KnowledgeMetadata.DOCUMENT_ID, documentId);
            metadata.put(KnowledgeMetadata.TITLE, entry.question());
            metadata.put(KnowledgeMetadata.SOURCE, file.name());
            metadata.put(KnowledgeMetadata.CHUNK_INDEX, index);
            metadata.put(KnowledgeMetadata.CONTENT_HASH, hash);
            metadata.put(KnowledgeMetadata.CREATED_AT, createdAt);
            String id = UUID.nameUUIDFromBytes((documentId + ":" + hash + ":" + index).getBytes(StandardCharsets.UTF_8))
                    .toString();
            chunks.add(Document.builder().id(id).text(entry.text()).metadata(metadata).build());
            index++;
        }
        return chunks;
    }
}
