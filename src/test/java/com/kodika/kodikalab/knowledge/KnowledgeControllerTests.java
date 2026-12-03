package com.kodika.kodikalab.knowledge;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kodika.kodikalab.common.exception.FieldValidationException;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.knowledge.dto.KnowledgeDocumentResponse;
import com.kodika.kodikalab.knowledge.dto.RelatedResource;
import com.kodika.kodikalab.knowledge.dto.ResourceResult;
import com.kodika.kodikalab.knowledge.dto.ResourcesForProblemResponse;
import com.kodika.kodikalab.knowledge.dto.ResourcesStatus;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** El contrato JSON de la API de recursos y sus errores {@code {message, errors, code?}}. */
class KnowledgeControllerTests {
    private final KnowledgeSearchService search = mock(KnowledgeSearchService.class);
    private final ProblemResourcesService problemResources = mock(ProblemResourcesService.class);
    private final KnowledgeDocumentService documents = mock(KnowledgeDocumentService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new KnowledgeController(search, problemResources, documents))
                .setControllerAdvice(new KnowledgeExceptionHandler()).build();
    }

    @Test
    void resourcesReturnTheContractFields() throws Exception {
        when(search.searchResources("dp", "Grafos", DifficultyLevel.INTERMEDIO, 3)).thenReturn(List.of(
                new ResourceResult("d1", "Guía", "guia.pdf", List.of("Grafos"), "INTERMEDIO", 4, "texto", 0.8)));

        mvc.perform(get("/knowledge/resources").param("query", "dp").param("topic", "Grafos")
                        .param("difficulty", "intermedio").param("limit", "3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].documentId").value("d1"))
                .andExpect(jsonPath("$[0].title").value("Guía"))
                .andExpect(jsonPath("$[0].source").value("guia.pdf"))
                .andExpect(jsonPath("$[0].topics[0]").value("Grafos"))
                .andExpect(jsonPath("$[0].difficulty").value("INTERMEDIO"))
                .andExpect(jsonPath("$[0].page").value(4))
                .andExpect(jsonPath("$[0].snippet").value("texto"))
                .andExpect(jsonPath("$[0].score").value(0.8));
    }

    @Test
    void emptyFiltersMeanNoFilter() throws Exception {
        when(search.searchResources(null, null, null, null)).thenReturn(List.of());

        mvc.perform(get("/knowledge/resources").param("topic", "").param("difficulty", ""))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void anInvalidDifficultyIsA400WithTheFieldError() throws Exception {
        mvc.perform(get("/knowledge/resources").param("difficulty", "EXPERTO"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.difficulty").value("Valores permitidos: PRINCIPIANTE, INTERMEDIO, AVANZADO"))
                .andExpect(jsonPath("$.code").doesNotExist());
    }

    @Test
    void forProblemReturnsDirectRelatedAndStatus() throws Exception {
        when(problemResources.forProblem(55, 12)).thenReturn(new ResourcesForProblemResponse(
                new ResourcesForProblemResponse.ProblemContext("Mochila", List.of("Programación dinámica"), "INTERMEDIO"),
                List.of(), List.of(new RelatedResource("d2", "Voraces", "v.pdf", List.of("Algoritmos voraces"),
                "INTERMEDIO", 2, "x", 0.5, "Algoritmos voraces", "Es un tema cercano")),
                ResourcesStatus.NO_DIRECT_MATCH, null));

        mvc.perform(get("/knowledge/resources/for-problem/55").param("teamId", "12"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.problem.title").value("Mochila"))
                .andExpect(jsonPath("$.problem.topics[0]").value("Programación dinámica"))
                .andExpect(jsonPath("$.problem.difficulty").value("INTERMEDIO"))
                .andExpect(jsonPath("$.direct.length()").value(0))
                .andExpect(jsonPath("$.related[0].relatedTopic").value("Algoritmos voraces"))
                .andExpect(jsonPath("$.related[0].reason").value("Es un tema cercano"))
                .andExpect(jsonPath("$.status").value("NO_DIRECT_MATCH"))
                .andExpect(jsonPath("$.message").doesNotExist());
    }

    @Test
    void forProblemWithoutTeamIdPassesNull() throws Exception {
        mvc.perform(get("/knowledge/resources/for-problem/55")).andExpect(status().isOk());

        verify(problemResources).forProblem(55, null);
    }

    @Test
    void anUnavailableCatalogIsA503WithTheCode() throws Exception {
        when(problemResources.forProblem(55, null)).thenThrow(new KnowledgeUnavailableException("down"));

        mvc.perform(get("/knowledge/resources/for-problem/55"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("KNOWLEDGE_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.errors").isMap());
    }

    @Test
    void anUnavailableUploadSaysTheDocumentCouldNotBeProcessedWhileSearchKeepsItsMessage() throws Exception {
        when(documents.upload(any(), any(), any(), any())).thenThrow(KnowledgeUnavailableException.forUpload(null));

        mvc.perform(multipart("/knowledge/documents").param("title", "Guía"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("KNOWLEDGE_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value("No se pudo procesar el documento en este momento. Inténtalo más tarde."));
    }

    @Test
    void aForbiddenPersonGetsA403() throws Exception {
        when(problemResources.forProblem(55, 12)).thenThrow(new ForbiddenException("No pertenece a este equipo"));

        mvc.perform(get("/knowledge/resources/for-problem/55").param("teamId", "12"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.message").value("No pertenece a este equipo"));
    }

    @Test
    void uploadAcceptsRepeatedTopicPartsAndReturnsTheDocument() throws Exception {
        when(documents.upload(any(), eq("Guía"), eq(List.of("dp", "grafos")), eq("AVANZADO"))).thenReturn(
                new KnowledgeDocumentResponse("d1", "RECURSO", "Guía", "g.pdf", List.of("dp", "grafos"), "AVANZADO", 12,
                        new KnowledgeDocumentResponse.Uploader(7, "Coach Uno"), OffsetDateTime.parse("2026-12-03T10:00:00Z"),
                        true));

        mvc.perform(multipart("/knowledge/documents")
                        .file(new MockMultipartFile("file", "g.pdf", "application/pdf", new byte[] {1}))
                        .param("title", "Guía").param("topics", "dp").param("topics", "grafos")
                        .param("difficulty", "AVANZADO"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.documentId").value("d1"))
                .andExpect(jsonPath("$.type").value("RECURSO"))
                .andExpect(jsonPath("$.chunks").value(12))
                .andExpect(jsonPath("$.uploadedBy.id").value(7))
                .andExpect(jsonPath("$.uploadedBy.fullName").value("Coach Uno"))
                .andExpect(jsonPath("$.ownedByMe").value(true))
                .andExpect(jsonPath("$.createdAt").exists());
    }

    @Test
    void uploadValidationErrorsKeepTheFieldNames() throws Exception {
        when(documents.upload(any(), any(), any(), any())).thenThrow(new FieldValidationException(
                "Los datos enviados deben corregirse", Map.of("file", "Solo se admiten archivos PDF")));

        mvc.perform(multipart("/knowledge/documents").param("title", "Guía"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.file").value("Solo se admiten archivos PDF"));
    }

    @Test
    void listAndDelete() throws Exception {
        when(documents.list(KnowledgeType.RECURSO)).thenReturn(List.of(new KnowledgeDocumentResponse("d1", "RECURSO", "Guía",
                "g.pdf", List.of("dp"), "INTERMEDIO", 3, new KnowledgeDocumentResponse.Uploader(7, "Coach Uno"),
                OffsetDateTime.parse("2026-12-03T10:00:00Z"), false)));

        mvc.perform(get("/knowledge/documents").param("type", "RECURSO")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].ownedByMe").value(false)).andExpect(jsonPath("$[0].difficulty").value("INTERMEDIO"));
        mvc.perform(delete("/knowledge/documents/d1")).andExpect(status().isNoContent());
        verify(documents).delete("d1");
    }
}
