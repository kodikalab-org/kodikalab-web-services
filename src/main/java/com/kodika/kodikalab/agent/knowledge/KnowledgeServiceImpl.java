package com.kodika.kodikalab.agent.knowledge;

import com.kodika.kodikalab.agent.knowledge.dto.KnowledgeChunkResponse;
import com.kodika.kodikalab.agent.knowledge.dto.KnowledgeIngestRequest;
import com.kodika.kodikalab.agent.knowledge.dto.KnowledgeSearchResponse;
import com.kodika.kodikalab.common.exception.BadRequestException;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
public class KnowledgeServiceImpl implements KnowledgeService {
    private static final Logger log = LoggerFactory.getLogger(KnowledgeServiceImpl.class);
    private static final int DEFAULT_LIMIT = 5;
    private static final int MAX_LIMIT = 10;
    private static final int CHUNK_SIZE = 900;
    private static final int CHUNK_OVERLAP = 150;

    private final KnowledgeChunkRepository repository;
    private final ObjectProvider<EmbeddingModel> embeddingModels;

    public KnowledgeServiceImpl(KnowledgeChunkRepository repository,
                                ObjectProvider<EmbeddingModel> embeddingModels) {
        this.repository = repository;
        this.embeddingModels = embeddingModels;
    }

    @Override
    @Transactional(readOnly = true)
    public KnowledgeSearchResponse search(String query, int limit) {
        String q = query == null ? "" : query.strip();
        if (q.length() < 2) {
            throw new BadRequestException("q debe tener al menos 2 caracteres");
        }
        int capped = Math.max(1, Math.min(limit <= 0 ? DEFAULT_LIMIT : limit, MAX_LIMIT));
        List<KnowledgeChunk> candidates = repository.lexicalSearch(q, Math.max(capped * 8, 20));
        if (candidates.isEmpty()) {
            candidates = repository.findAll().stream()
                    .sorted(Comparator.comparing(KnowledgeChunk::getId, Comparator.nullsLast(Comparator.reverseOrder())))
                    .limit(200)
                    .toList();
        }

        Map<Integer, ScoredChunk> byId = new LinkedHashMap<>();
        for (KnowledgeChunk chunk : candidates) {
            double lexical = lexicalScore(chunk.getContent(), q);
            byId.put(chunk.getId(), new ScoredChunk(chunk, lexical, 0.0, lexical));
        }

        float[] queryEmbedding = embed(q);
        if (queryEmbedding != null) {
            try {
                List<Object[]> vectorRows = repository.vectorSearch(toVectorLiteral(queryEmbedding), Math.max(capped * 8, 20));
                for (Object[] row : vectorRows) {
                    Integer id = asInteger(row[0]);
                    if (id == null) continue;
                    double vectorScore = normalizeVectorScore(asDouble(row[7]));
                    ScoredChunk existing = byId.get(id);
                    if (existing != null) {
                        double combined = (0.80 * vectorScore) + (0.20 * existing.lexicalScore());
                        byId.put(id, new ScoredChunk(existing.chunk(), existing.lexicalScore(), vectorScore, combined));
                    } else {
                        KnowledgeChunk chunk = repository.findById(id).orElse(null);
                        if (chunk != null) {
                            double lexical = lexicalScore(chunk.getContent(), q);
                            double combined = (0.80 * vectorScore) + (0.20 * lexical);
                            byId.put(id, new ScoredChunk(chunk, lexical, vectorScore, combined));
                        }
                    }
                }
            } catch (RuntimeException e) {
                log.warn("Búsqueda vectorial pgvector no disponible, se usa fallback léxico: {}", e.getClass().getSimpleName());
            }
        }

        List<KnowledgeChunkResponse> results = byId.values().stream()
                .sorted(Comparator.comparingDouble(ScoredChunk::score).reversed())
                .limit(capped)
                .map(sc -> new KnowledgeChunkResponse(sc.chunk().getId(), sc.chunk().getSource(), sc.chunk().getTitle(),
                        sc.chunk().getPage(), snippet(sc.chunk().getContent()), round(sc.score())))
                .toList();
        return new KnowledgeSearchResponse(q, results);
    }

    @Override
    @Transactional
    public List<KnowledgeChunkResponse> ingestText(KnowledgeIngestRequest request) {
        String text = request.text() == null ? "" : request.text().strip();
        if (text.isBlank()) {
            throw new BadRequestException("El texto a ingerir no puede estar vacío");
        }
        return saveChunks(request.source().strip(), request.title().strip(), split(text, null));
    }

    @Override
    @Transactional
    public List<KnowledgeChunkResponse> ingestPdf(MultipartFile file, String title) {
        if (file == null || file.isEmpty()) {
            throw new BadRequestException("Debe adjuntar un PDF");
        }
        String source = file.getOriginalFilename() == null || file.getOriginalFilename().isBlank()
                ? "documento.pdf" : file.getOriginalFilename().strip();
        String resolvedTitle = title == null || title.isBlank() ? source : title.strip();
        List<ChunkDraft> drafts = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(file.getBytes())) {
            PDFTextStripper stripper = new PDFTextStripper();
            int pages = document.getNumberOfPages();
            for (int page = 1; page <= pages; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String pageText = stripper.getText(document);
                if (pageText != null && !pageText.isBlank()) {
                    drafts.addAll(split(pageText, page));
                }
            }
        } catch (IOException e) {
            throw new BadRequestException("No se pudo leer el PDF");
        }
        if (drafts.isEmpty()) {
            throw new BadRequestException("El PDF no contiene texto extraíble");
        }
        return saveChunks(source, resolvedTitle, drafts);
    }

    private List<KnowledgeChunkResponse> saveChunks(String source, String title, List<ChunkDraft> drafts) {
        List<KnowledgeChunkResponse> saved = new ArrayList<>();
        int index = 0;
        for (ChunkDraft draft : drafts) {
            KnowledgeChunk chunk = new KnowledgeChunk();
            chunk.setSource(source);
            chunk.setTitle(title);
            chunk.setPage(draft.page());
            chunk.setChunkIndex(index++);
            chunk.setContent(draft.content());
            chunk.setCreatedAt(OffsetDateTime.now());
            KnowledgeChunk persisted = repository.save(chunk);
            storeEmbedding(persisted.getId(), draft.content());
            saved.add(new KnowledgeChunkResponse(persisted.getId(), source, title, draft.page(), snippet(draft.content()), 1.0));
        }
        return saved;
    }

    private void storeEmbedding(Integer id, String content) {
        float[] embedding = embed(content);
        if (id == null || embedding == null) {
            return;
        }
        try {
            repository.updateEmbedding(id, toVectorLiteral(embedding));
        } catch (RuntimeException e) {
            log.warn("No se pudo guardar embedding pgvector para chunk {}: {}", id, e.getClass().getSimpleName());
        }
    }

    private float[] embed(String text) {
        EmbeddingModel model = embeddingModels.getIfAvailable();
        if (model == null || text == null || text.isBlank()) {
            return null;
        }
        try {
            return model.embed(text.length() > 2000 ? text.substring(0, 2000) : text);
        } catch (RuntimeException e) {
            log.warn("No se pudo generar embedding, se usa fallback léxico: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    static String toVectorLiteral(float[] embedding) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < embedding.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(Float.toString(embedding[i]));
        }
        sb.append(']');
        return sb.toString();
    }

    private static List<ChunkDraft> split(String text, Integer page) {
        String normalized = text.replaceAll("\\s+", " ").strip();
        List<ChunkDraft> chunks = new ArrayList<>();
        if (normalized.isBlank()) return chunks;
        int start = 0;
        while (start < normalized.length()) {
            int end = Math.min(normalized.length(), start + CHUNK_SIZE);
            if (end < normalized.length()) {
                int space = normalized.lastIndexOf(' ', end);
                if (space > start + 200) end = space;
            }
            String piece = normalized.substring(start, end).strip();
            if (piece.length() >= 40) {
                chunks.add(new ChunkDraft(page, piece));
            }
            if (end >= normalized.length()) break;
            start = Math.max(end - CHUNK_OVERLAP, start + 1);
        }
        return chunks;
    }

    private static double lexicalScore(String content, String query) {
        if (content == null || content.isBlank()) return 0;
        String haystack = content.toLowerCase(Locale.ROOT);
        String needle = query.toLowerCase(Locale.ROOT);
        double score = haystack.contains(needle) ? 1.0 : 0.0;
        String[] terms = needle.split("\\s+");
        int hits = 0;
        for (String term : terms) {
            if (term.length() > 2 && haystack.contains(term)) hits++;
        }
        if (terms.length > 0) score = Math.max(score, (double) hits / terms.length);
        return score;
    }

    private static double normalizeVectorScore(double cosineDistanceScore) {
        if (Double.isNaN(cosineDistanceScore) || Double.isInfinite(cosineDistanceScore)) return 0.0;
        return Math.max(0.0, Math.min(1.0, cosineDistanceScore));
    }

    private static String snippet(String content) {
        String clean = content.replaceAll("\\s+", " ").strip();
        return clean.length() <= 240 ? clean : clean.substring(0, 237) + "...";
    }

    private static double round(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    private static Integer asInteger(Object value) {
        if (value instanceof Integer i) return i;
        if (value instanceof Number n) return n.intValue();
        return null;
    }

    private static double asDouble(Object value) {
        if (value instanceof Number n) return n.doubleValue();
        return 0.0;
    }

    private record ChunkDraft(Integer page, String content) {}

    private record ScoredChunk(KnowledgeChunk chunk, double lexicalScore, double vectorScore, double score) {}
}
