package com.kodika.kodikalab.knowledge;

import com.kodika.kodikalab.common.exception.FieldValidationException;
import com.kodika.kodikalab.knowledge.dto.FaqResult;
import com.kodika.kodikalab.knowledge.dto.ResourceResult;
import com.kodika.kodikalab.recommendations.CodeforcesTopicTags;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Búsqueda en el conocimiento: semántica (pgvector) y, si el proveedor de embeddings falla, búsqueda de texto de
 * PostgreSQL. Si tampoco se puede consultar la base, {@link KnowledgeUnavailableException}. No usa transacciones: los
 * embeddings de la consulta se piden fuera de cualquier conexión de base de datos abierta.
 */
@Service
public class KnowledgeSearchService {
    private static final Logger log = LoggerFactory.getLogger(KnowledgeSearchService.class);
    static final int DEFAULT_LIMIT = 5;
    static final int MAX_LIMIT = 50;
    private static final int SNIPPET = 240;
    private static final String ANSWER_PREFIX = "Respuesta:";

    private final KnowledgeRepository repository;
    private final FaqCatalog faqCatalog;
    private final FaqIndexer faqIndexer;
    private final KnowledgeProperties properties;

    public KnowledgeSearchService(KnowledgeRepository repository, FaqCatalog faqCatalog, FaqIndexer faqIndexer,
                                  KnowledgeProperties properties) {
        this.repository = repository;
        this.faqCatalog = faqCatalog;
        this.faqIndexer = faqIndexer;
        this.properties = properties;
    }

    /**
     * Recursos académicos. Con {@code query} los ordena por pertinencia; sin ella lista los documentos que cumplan los
     * filtros (sin vista previa). {@code topic} y {@code level} restringen y pueden faltar.
     */
    public List<ResourceResult> searchResources(String query, String topic, DifficultyLevel level, Integer limit) {
        int capped = cap(limit);
        List<String> keys = topic == null || topic.isBlank() ? List.of()
                : List.of(CodeforcesTopicTags.canonicalKey(topic));
        List<DifficultyLevel> levels = level == null ? List.of() : List.of(level);
        if (query == null || query.isBlank()) {
            return browse(keys, levels, capped);
        }
        if (query.strip().length() < 2) {
            throw new FieldValidationException("Los datos enviados deben corregirse",
                    Map.of("query", "La búsqueda debe tener al menos 2 caracteres"));
        }
        KnowledgeFilter filter = new KnowledgeFilter(List.of(KnowledgeType.RECURSO), keys, levels);
        return rank(query.strip(), filter, capped, properties.minSimilarity(), true).stream().map(KnowledgeSearchService::result)
                .toList();
    }

    /** Preguntas frecuentes pertinentes; con la base o los embeddings caídos responde por coincidencia de palabras. */
    public List<FaqResult> searchFaq(String query, Integer limit) {
        if (query == null || query.strip().length() < 2) {
            return List.of();
        }
        int capped = cap(limit);
        faqIndexer.retryIfPending();
        try {
            return rank(query.strip(), KnowledgeFilter.of(KnowledgeType.FAQ), capped, properties.minSimilarity(),
                    false).stream()
                    .map(hit -> new FaqResult(hit.title(), answer(hit.content()), hit.source(), round(hit.score())))
                    .toList();
        } catch (KnowledgeUnavailableException e) {
            log.info("Preguntas frecuentes por coincidencia de palabras: conocimiento no disponible");
            return faqCatalog.keywordSearch(query, capped);
        }
    }

    /**
     * Mejores fragmentos: uno por documento ({@code onePerDocument}, para recursos) o todos los que lleguen (las
     * preguntas frecuentes son entradas distintas de un mismo archivo). Busca por similitud y, si los embeddings fallan, por texto. Lanza
     * {@link KnowledgeUnavailableException} si ninguna de las dos se puede hacer.
     */
    List<KnowledgeHit> rank(String query, KnowledgeFilter filter, int limit, double minScore,
                         boolean onePerDocument) {
        List<KnowledgeHit> hits;
        try {
            hits = repository.vectorSearch(query, filter, limit * 4, minScore);
        } catch (KnowledgeUnavailableException e) {
            log.info("Búsqueda semántica no disponible; se usa la búsqueda de texto");
            hits = repository.textSearch(query, filter, limit * 4);
        }
        Map<String, KnowledgeHit> best = new LinkedHashMap<>();
        for (KnowledgeHit hit : hits) {
            best.merge(onePerDocument ? hit.documentId() : hit.documentId() + "#" + hit.chunkIndex(), hit, (a, b) -> a.score() >= b.score() ? a : b);
        }
        return best.values().stream().sorted(Comparator.comparingDouble(KnowledgeHit::score).reversed()).limit(limit)
                .toList();
    }

    /** Fragmentos cuyo texto menciona lo buscado (texto de PostgreSQL, sin similitud), uno por documento. */
    List<KnowledgeHit> mentions(String query, KnowledgeFilter filter, int limit) {
        Map<String, KnowledgeHit> best = new LinkedHashMap<>();
        for (KnowledgeHit hit : repository.textSearch(query, filter, limit * 4)) {
            best.merge(hit.documentId(), hit, (a, b) -> a.score() >= b.score() ? a : b);
        }
        return best.values().stream().limit(limit).toList();
    }

    private List<ResourceResult> browse(List<String> keys, List<DifficultyLevel> levels, int limit) {
        List<ResourceResult> results = new ArrayList<>();
        for (StoredDocument document : repository.listDocuments(KnowledgeType.RECURSO)) {
            boolean topicOk = keys.isEmpty() || document.topics().stream()
                    .anyMatch(name -> keys.contains(CodeforcesTopicTags.canonicalKey(name)));
            boolean levelOk = levels.isEmpty() || levels.contains(document.difficulty());
            if (topicOk && levelOk) {
                results.add(new ResourceResult(document.documentId(), document.title(), document.source(),
                        document.topics(), name(document.difficulty()), null, "", 0));
            }
        }
        return results.stream().limit(limit).toList();
    }

    static ResourceResult result(KnowledgeHit hit) {
        return new ResourceResult(hit.documentId(), hit.title(), hit.source(), hit.topics(), name(hit.difficulty()),
                hit.page(), KnowledgeChunker.snippet(hit.content(), SNIPPET), round(hit.score()));
    }

    static String name(DifficultyLevel level) {
        return level == null ? null : level.name();
    }

    static double round(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    private static String answer(String content) {
        int at = content.indexOf(ANSWER_PREFIX);
        return (at < 0 ? content : content.substring(at + ANSWER_PREFIX.length())).strip();
    }

    private static int cap(Integer limit) {
        return Math.max(1, Math.min(limit == null || limit <= 0 ? DEFAULT_LIMIT : limit, MAX_LIMIT));
    }
}
