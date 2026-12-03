package com.kodika.kodikalab.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.kodika.kodikalab.common.exception.FieldValidationException;
import com.kodika.kodikalab.knowledge.dto.FaqResult;
import com.kodika.kodikalab.knowledge.dto.ResourceResult;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class KnowledgeSearchServiceTests {
    private final InMemoryKnowledgeRepository repository = new InMemoryKnowledgeRepository();
    private final FaqCatalog catalog = new FaqCatalog() {
        @Override
        public List<FaqFile> files() {
            return List.of(FaqCatalog.parse("faq/grupos.md", """
                    # Grupos
                    ## Cómo me uno a un grupo
                    Pulsa Unirme con el código de invitación del grupo y espera la respuesta del coach.
                    ## Cómo abandono un grupo
                    Entra al grupo y pulsa Salir del grupo.
                    """));
        }
    };
    private final FaqIndexer indexer = new FaqIndexer(repository, catalog);
    private final KnowledgeSearchService service = new KnowledgeSearchService(repository, catalog, indexer,
            KnowledgeTestData.PROPERTIES);

    @BeforeEach
    void library() {
        repository.add(List.of(
                KnowledgeTestData.resource("dp", "Guía de DP", "programacion dinamica memoizacion de subproblemas",
                        DifficultyLevel.INTERMEDIO, "Programación dinámica"),
                KnowledgeTestData.resource("graphs", "Grafos", "recorridos en anchura y profundidad de grafos",
                        DifficultyLevel.PRINCIPIANTE, "Grafos"),
                KnowledgeTestData.faq("faq", "Cómo me uno a un grupo", "Pulsa Unirme con el código del grupo")));
    }

    @Test
    void searchReturnsTheRelevantResourceAndNeverFaqEntries() {
        List<ResourceResult> results = service.searchResources("programacion dinamica", null, null, null);

        assertThat(results).extracting(ResourceResult::documentId).containsExactly("dp");
        assertThat(results.get(0).topics()).containsExactly("Programación dinámica");
        assertThat(results.get(0).difficulty()).isEqualTo("INTERMEDIO");
        assertThat(results.get(0).page()).isEqualTo(3);
        assertThat(results.get(0).snippet()).contains("memoizacion");
    }

    @Test
    void topicAndDifficultyFiltersRestrictTheResults() {
        assertThat(service.searchResources("recorridos grafos", "Grafos", DifficultyLevel.PRINCIPIANTE, null)).hasSize(1);
        assertThat(service.searchResources("recorridos grafos", "Grafos", DifficultyLevel.AVANZADO, null)).isEmpty();
        assertThat(service.searchResources("recorridos grafos", "dp", null, null)).isEmpty();
    }

    @Test
    void withoutAQueryItListsTheResourcesThatMatchTheFilters() {
        assertThat(service.searchResources(null, null, null, null)).extracting(ResourceResult::documentId)
                .containsExactlyInAnyOrder("dp", "graphs");
        assertThat(service.searchResources("  ", "Programación dinámica", null, null))
                .extracting(ResourceResult::documentId).containsExactly("dp");
        assertThat(service.searchResources("", null, DifficultyLevel.PRINCIPIANTE, null))
                .extracting(ResourceResult::documentId).containsExactly("graphs");
    }

    @Test
    void aTooShortQueryIsRejected() {
        assertThatThrownBy(() -> service.searchResources("a", null, null, null))
                .isInstanceOfSatisfying(FieldValidationException.class,
                        e -> assertThat(e.getErrors()).containsKey("query"));
    }

    @Test
    void whenEmbeddingsFailTheSearchFallsBackToPostgresTextSearch() {
        repository.embeddingsDown = true;

        List<ResourceResult> results = service.searchResources("memoizacion", null, null, null);

        assertThat(results).extracting(ResourceResult::documentId).containsExactly("dp");
    }

    @Test
    void whenTheStoreCannotBeQueriedTheSearchIsUnavailable() {
        repository.storeDown = true;

        assertThatThrownBy(() -> service.searchResources("memoizacion", null, null, null))
                .isInstanceOf(KnowledgeUnavailableException.class);
    }

    @Test
    void faqSearchReturnsTheQuestionAndAnswerOfTheBestEntry() {
        List<FaqResult> results = service.searchFaq("como me uno a un grupo con el codigo de invitacion", 3);

        assertThat(results).isNotEmpty();
        assertThat(results.get(0).question()).isEqualTo("Cómo me uno a un grupo");
        assertThat(results.get(0).answer()).startsWith("Pulsa Unirme").doesNotContain("Respuesta:");
    }

    @Test
    void faqSearchFindsNothingForAnUnrelatedQuestion() {
        assertThat(service.searchFaq("receta de pastel de chocolate", 3)).isEmpty();
    }

    @Test
    void faqSearchDegradesToTheVersionedFilesWhenTheStoreIsDown() {
        repository.storeDown = true;

        List<FaqResult> results = service.searchFaq("como abandono un grupo", 3);

        assertThat(results).extracting(FaqResult::question).contains("Cómo abandono un grupo");
    }
}
