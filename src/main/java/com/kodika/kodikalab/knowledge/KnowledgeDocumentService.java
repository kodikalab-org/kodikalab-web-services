package com.kodika.kodikalab.knowledge;

import com.kodika.kodikalab.common.exception.ConflictException;
import com.kodika.kodikalab.common.exception.FieldValidationException;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.knowledge.dto.KnowledgeDocumentResponse;
import com.kodika.kodikalab.knowledge.dto.KnowledgeDocumentResponse.Uploader;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.recommendations.CodeforcesTopicTags;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

/**
 * Recursos académicos (PDF) del coach: subir, listar y eliminar. Subir es todo o nada: si algún fragmento no se puede
 * guardar (por ejemplo, falla el proveedor de embeddings) no queda ninguno del documento. Sin transacciones: los
 * embeddings se calculan antes de escribir y nunca con una conexión de base de datos abierta.
 */
@Service
public class KnowledgeDocumentService {
    private static final Logger log = LoggerFactory.getLogger(KnowledgeDocumentService.class);
    static final long MAX_BYTES = 20L * 1024 * 1024;
    static final int MAX_TOPICS = 10;
    static final int MAX_SOURCE = 200;
    private static final int BATCH = 64;
    private static final String VALIDATION = "Los datos enviados deben corregirse";
    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);

    private final KnowledgeRepository repository;
    private final CurrentUserResolver currentUser;
    private final KnowledgeProperties properties;

    public KnowledgeDocumentService(KnowledgeRepository repository, CurrentUserResolver currentUser,
                                    KnowledgeProperties properties) {
        this.repository = repository;
        this.currentUser = currentUser;
        this.properties = properties;
    }

    public KnowledgeDocumentResponse upload(MultipartFile file, String title, List<String> topics, String difficulty) {
        User coach = coach();
        Map<String, String> errors = new LinkedHashMap<>();
        String cleanTitle = title == null ? "" : title.strip();
        if (cleanTitle.length() < 3 || cleanTitle.length() > 200) {
            errors.put("title", "El título debe tener entre 3 y 200 caracteres");
        }
        List<String> labels = topicLabels(topics, errors);
        DifficultyLevel level = DifficultyLevel.parse(difficulty).orElse(null);
        if (level == null) {
            errors.put("difficulty", "Valores permitidos: PRINCIPIANTE, INTERMEDIO, AVANZADO");
        }
        byte[] bytes = readPdf(file, errors);
        if (!errors.isEmpty()) {
            throw new FieldValidationException(VALIDATION, errors);
        }

        List<KnowledgeChunker.Piece> pieces = extract(bytes);
        if (pieces.isEmpty()) {
            throw new FieldValidationException(VALIDATION, Map.of("file", "El PDF no contiene texto extraíble"));
        }
        if (pieces.size() > properties.maxChunks()) {
            throw new FieldValidationException(VALIDATION, Map.of("file",
                    "El PDF es demasiado extenso para indexarlo; sube un capítulo o una parte del libro"));
        }
        String hash = ContentHash.sha256(bytes);
        try {
            if (repository.findByHash(KnowledgeType.RECURSO, hash).isPresent()) {
                throw new ConflictException("Este PDF ya fue cargado");
            }
        } catch (KnowledgeUnavailableException e) {
            throw KnowledgeUnavailableException.forUpload(e);
        }

        String documentId = UUID.randomUUID().toString();
        String source = baseName(file.getOriginalFilename());
        String createdAt = OffsetDateTime.now().toString();
        List<Document> chunks = new ArrayList<>();
        for (int i = 0; i < pieces.size(); i++) {
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put(KnowledgeMetadata.TYPE, KnowledgeType.RECURSO.name());
            metadata.put(KnowledgeMetadata.DOCUMENT_ID, documentId);
            metadata.put(KnowledgeMetadata.TITLE, cleanTitle);
            metadata.put(KnowledgeMetadata.SOURCE, source);
            metadata.put(KnowledgeMetadata.TOPICS, labels.stream().map(CodeforcesTopicTags::canonicalKey).toList());
            metadata.put(KnowledgeMetadata.TOPIC_LABELS, labels);
            metadata.put(KnowledgeMetadata.DIFFICULTY, level.name());
            metadata.put(KnowledgeMetadata.PAGE, pieces.get(i).page());
            metadata.put(KnowledgeMetadata.CHUNK_INDEX, i);
            metadata.put(KnowledgeMetadata.UPLOADED_BY, coach.getId());
            metadata.put(KnowledgeMetadata.UPLOADED_BY_NAME, coach.getFullName());
            metadata.put(KnowledgeMetadata.CONTENT_HASH, hash);
            metadata.put(KnowledgeMetadata.CREATED_AT, createdAt);
            chunks.add(Document.builder().id(UUID.randomUUID().toString()).text(pieces.get(i).content())
                    .metadata(metadata).build());
        }
        store(documentId, chunks);
        return new KnowledgeDocumentResponse(documentId, KnowledgeType.RECURSO.name(), cleanTitle, source, labels,
                level.name(), chunks.size(), new Uploader(coach.getId(), coach.getFullName()),
                OffsetDateTime.parse(createdAt), true);
    }

    public List<KnowledgeDocumentResponse> list(KnowledgeType type) {
        User coach = coach();
        return repository.listDocuments(type == null ? KnowledgeType.RECURSO : type).stream()
                .map(document -> response(document, coach)).toList();
    }

    public void delete(String documentId) {
        User coach = coach();
        StoredDocument document = parse(documentId).flatMap(id -> repository.findDocument(id.toString()))
                .orElseThrow(() -> new NotFoundException("El documento no existe"));
        if (document.type() != KnowledgeType.RECURSO) {
            throw new ForbiddenException("Las preguntas frecuentes no se eliminan desde la aplicación");
        }
        if (!coach.getId().equals(document.uploadedBy())) {
            throw new ForbiddenException("Solo quien subió el documento puede eliminarlo");
        }
        repository.deleteByDocument(document.documentId());
    }

    private void store(String documentId, List<Document> chunks) {
        try {
            for (int from = 0; from < chunks.size(); from += BATCH) {
                repository.add(chunks.subList(from, Math.min(chunks.size(), from + BATCH)));
            }
        } catch (RuntimeException e) {
            try {
                repository.deleteByDocument(documentId);
            } catch (RuntimeException cleanup) {
                log.warn("No se pudo limpiar el documento incompleto {}", documentId);
            }
            throw e instanceof KnowledgeUnavailableException unavailable
                    ? KnowledgeUnavailableException.forUpload(unavailable) : e;
        }
    }

    /** Solo el nombre del archivo: sin carpetas (con / o con la barra invertida) y con un largo acotado. */
    static String baseName(String clientName) {
        String name = clientName == null ? "" : clientName.strip();
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf((char) 92)) + 1).strip();
        if (name.isEmpty() || name.equals("..")) {
            return "documento.pdf";
        }
        return name.length() <= MAX_SOURCE ? name : name.substring(0, MAX_SOURCE - 4) + ".pdf";
    }

    private static KnowledgeDocumentResponse response(StoredDocument document, User viewer) {
        Uploader uploader = document.uploadedBy() == null ? null
                : new Uploader(document.uploadedBy(), document.uploadedByName());
        return new KnowledgeDocumentResponse(document.documentId(), document.type().name(), document.title(),
                document.source(), document.topics(), KnowledgeSearchService.name(document.difficulty()),
                document.chunks(), uploader, document.createdAt(),
                document.uploadedBy() != null && document.uploadedBy().equals(viewer.getId()));
    }

    private User coach() {
        User user = currentUser.currentUser();
        if (user.getStatus() != UserStatus.ACTIVO || user.getRole() != Role.COACH) {
            throw new ForbiddenException("Solo un coach activo puede gestionar los recursos");
        }
        return user;
    }

    private static java.util.Optional<UUID> parse(String value) {
        try {
            return java.util.Optional.of(UUID.fromString(value));
        } catch (IllegalArgumentException | NullPointerException e) {
            return java.util.Optional.empty();
        }
    }

    /** Acepta un valor por tema o varios separados por comas; sin repetidos (por clave del tema). */
    static List<String> topicLabels(List<String> topics, Map<String, String> errors) {
        Map<String, String> byKey = new LinkedHashMap<>();
        if (topics != null) {
            for (String raw : topics) {
                for (String part : raw == null ? new String[0] : raw.split(",")) {
                    String label = part.strip();
                    if (label.isEmpty()) {
                        continue;
                    }
                    if (label.length() > 80) {
                        errors.put("topics", "Cada tema debe tener como máximo 80 caracteres");
                    }
                    byKey.putIfAbsent(CodeforcesTopicTags.canonicalKey(label), label);
                }
            }
        }
        if (byKey.isEmpty()) {
            errors.putIfAbsent("topics", "Indica al menos un tema");
        } else if (byKey.size() > MAX_TOPICS) {
            errors.put("topics", "Indica como máximo " + MAX_TOPICS + " temas");
        }
        return List.copyOf(byKey.values());
    }

    private static byte[] readPdf(MultipartFile file, Map<String, String> errors) {
        if (file == null || file.isEmpty()) {
            errors.put("file", "Debe adjuntar un PDF");
            return null;
        }
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase(java.util.Locale.ROOT);
        if (file.getSize() > MAX_BYTES) {
            errors.put("file", "El PDF no puede pesar más de 20 MB");
            return null;
        }
        try {
            byte[] bytes = file.getBytes();
            boolean magic = bytes.length >= PDF_MAGIC.length
                    && java.util.Arrays.equals(java.util.Arrays.copyOf(bytes, PDF_MAGIC.length), PDF_MAGIC);
            if (!name.endsWith(".pdf") || !magic) {
                errors.put("file", "Solo se admiten archivos PDF");
                return null;
            }
            return bytes;
        } catch (IOException e) {
            errors.put("file", "No se pudo leer el archivo");
            return null;
        }
    }

    /**
     * Extrae el texto página a página. Los flujos del PDF van a archivos temporales (no a memoria), se rechaza lo que
     * tenga más páginas de las permitidas antes de extraer nada y se corta en cuanto se supera el tope de fragmentos.
     */
    private List<KnowledgeChunker.Piece> extract(byte[] bytes) {
        List<KnowledgeChunker.Piece> pieces = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(bytes, "", null, null, IOUtils.createTempFileOnlyStreamCache())) {
            if (document.getNumberOfPages() > properties.maxPages()) {
                throw new FieldValidationException(VALIDATION, Map.of("file",
                        "El PDF no puede tener más de " + properties.maxPages() + " páginas; sube una parte del libro"));
            }
            PDFTextStripper stripper = new PDFTextStripper();
            for (int page = 1; page <= document.getNumberOfPages(); page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                pieces.addAll(KnowledgeChunker.split(stripper.getText(document), page));
                if (pieces.size() > properties.maxChunks()) {
                    return pieces;
                }
            }
        } catch (IOException e) {
            throw new FieldValidationException(VALIDATION, Map.of("file", "No se pudo leer el PDF: está dañado o protegido"));
        }
        return pieces;
    }
}
