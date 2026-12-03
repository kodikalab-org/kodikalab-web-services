package com.kodika.kodikalab.knowledge;

import com.kodika.kodikalab.common.exception.FieldValidationException;
import com.kodika.kodikalab.knowledge.dto.KnowledgeDocumentResponse;
import com.kodika.kodikalab.knowledge.dto.ResourceResult;
import com.kodika.kodikalab.knowledge.dto.ResourcesForProblemResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Recursos académicos (PDF cargados por el coach) y su búsqueda. Rutas de gestión: solo COACH (SecurityConfig). */
@RestController
@RequestMapping("/knowledge")
@Tag(name = "Recursos académicos", description = "Biblioteca de recursos en PDF y búsqueda semántica")
public class KnowledgeController {
    private final KnowledgeSearchService search;
    private final ProblemResourcesService problemResources;
    private final KnowledgeDocumentService documents;

    public KnowledgeController(KnowledgeSearchService search, ProblemResourcesService problemResources,
                               KnowledgeDocumentService documents) {
        this.search = search;
        this.problemResources = problemResources;
        this.documents = documents;
    }

    @Operation(summary = "Buscar recursos académicos",
            description = "Sin query lista los recursos que cumplan los filtros; con query los ordena por pertinencia.")
    @GetMapping("/resources")
    public List<ResourceResult> resources(@RequestParam(required = false) String query,
                                          @RequestParam(required = false) String topic,
                                          @RequestParam(required = false) String difficulty,
                                          @RequestParam(required = false) Integer limit) {
        return search.searchResources(query, topic, level(difficulty), limit);
    }

    @Operation(summary = "Recursos para un problema asignado",
            description = "Directos (tema y nivel del problema) o, si no hay, de temas relacionados.")
    @GetMapping("/resources/for-problem/{competitionProblemId}")
    public ResourcesForProblemResponse forProblem(@PathVariable Integer competitionProblemId,
                                                  @RequestParam(required = false) Integer teamId) {
        return problemResources.forProblem(competitionProblemId, teamId);
    }

    @Operation(summary = "Listar documentos de conocimiento (coach)")
    @GetMapping("/documents")
    public List<KnowledgeDocumentResponse> list(@RequestParam(required = false) KnowledgeType type) {
        return documents.list(type);
    }

    @Operation(summary = "Subir un PDF de recursos (coach)")
    @PostMapping(value = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public KnowledgeDocumentResponse upload(@RequestParam(value = "file", required = false) MultipartFile file,
                                            @RequestParam(required = false) String title,
                                            @RequestParam(required = false) List<String> topics,
                                            @RequestParam(required = false) String difficulty) {
        return documents.upload(file, title, topics, difficulty);
    }

    @Operation(summary = "Eliminar un documento propio (coach)")
    @DeleteMapping("/documents/{documentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String documentId) {
        documents.delete(documentId);
    }

    private static DifficultyLevel level(String difficulty) {
        if (difficulty == null || difficulty.isBlank()) {
            return null;
        }
        return DifficultyLevel.parse(difficulty).orElseThrow(() -> new FieldValidationException(
                "Los criterios de búsqueda deben corregirse",
                Map.of("difficulty", "Valores permitidos: PRINCIPIANTE, INTERMEDIO, AVANZADO")));
    }
}
