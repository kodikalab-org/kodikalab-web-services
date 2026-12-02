package com.kodika.kodikalab.agent.knowledge;

import com.kodika.kodikalab.agent.knowledge.dto.KnowledgeIngestRequest;
import com.kodika.kodikalab.agent.knowledge.dto.KnowledgeSearchResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/agent/knowledge")
@Tag(name = "Asistente de IA", description = "Conocimiento RAG para el agente")
public class KnowledgeController {
    private final KnowledgeService knowledgeService;

    public KnowledgeController(KnowledgeService knowledgeService) {
        this.knowledgeService = knowledgeService;
    }

    @Operation(summary = "Buscar fragmentos recuperados por RAG",
            description = "Acceso restringido. Devuelve fragmentos relevantes para inspección y depuración.")
    @GetMapping("/search")
    @PreAuthorize("hasRole('COACH')")
    public KnowledgeSearchResponse search(@RequestParam("q") String query,
                                          @RequestParam(name = "limit", defaultValue = "5") int limit) {
        return knowledgeService.search(query, limit);
    }

    @Operation(summary = "Ingerir texto en la base de conocimiento RAG")
    @PostMapping("/ingest/text")
    @PreAuthorize("hasRole('COACH')")
    public Object ingestText(@Valid @RequestBody KnowledgeIngestRequest request) {
        return knowledgeService.ingestText(request);
    }

    @Operation(summary = "Ingerir PDF en la base de conocimiento RAG")
    @PostMapping(value = "/ingest/pdf", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('COACH')")
    public Object ingestPdf(@RequestPart("file") MultipartFile file,
                            @RequestParam(name = "title", required = false) String title) {
        return knowledgeService.ingestPdf(file, title);
    }
}
