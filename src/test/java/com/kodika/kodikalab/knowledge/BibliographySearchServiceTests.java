package com.kodika.kodikalab.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.kodika.kodikalab.common.exception.FieldValidationException;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.knowledge.dto.BibliographySearchResponse;
import com.kodika.kodikalab.knowledge.dto.BibliographySearchStatus;
import com.kodika.kodikalab.problems.problem.ProblemService;
import com.kodika.kodikalab.problems.problem.SourcePlatform;
import com.kodika.kodikalab.problems.problem.dto.ProblemSummary;
import com.kodika.kodikalab.problems.problemtopic.ProblemTopicService;
import com.kodika.kodikalab.problems.problemtopic.dto.ProblemTopicData;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** US-20: búsqueda de bibliografía para un reto (coincidencia directa, temas relacionados o sin resultados). */
class BibliographySearchServiceTests {
    private final InMemoryKnowledgeRepository repository = new InMemoryKnowledgeRepository();
    private final CurrentUserResolver currentUser = mock(CurrentUserResolver.class);
    private final ProblemService problems = mock(ProblemService.class);
    private final ProblemTopicService topics = mock(ProblemTopicService.class);
    private final KnowledgeSearchService search = new KnowledgeSearchService(repository, new FaqCatalog(),
            new FaqIndexer(repository, new FaqCatalog()), KnowledgeTestData.PROPERTIES);
    private final BibliographySearchService service = new BibliographySearchService(currentUser, problems, topics,
            search, repository);
    private final User user = new User();

    @BeforeEach
    void setUp() {
        user.setRole(Role.COACH);
        user.setStatus(UserStatus.ACTIVO);
        when(currentUser.currentUser()).thenReturn(user);
        ProblemSummary problem = new ProblemSummary(9, "Mochila", "https://x", SourcePlatform.CODEFORCES, "1A",
                "1400", 1000, 256);
        when(problems.findSummariesByIds(any())).thenReturn(List.of(problem));
        when(topics.findTopicsByProblemIds(any()))
                .thenReturn(List.of(new ProblemTopicData(9, 1, "Programación dinámica")));
        repository.add(List.of(
                KnowledgeTestData.resource("greedy", "Algoritmos voraces", "intercambio de argumentos con dijkstra",
                        DifficultyLevel.INTERMEDIO, "Algoritmos voraces"),
                KnowledgeTestData.resource("graphs", "Manual de grafos", "recorridos y componentes",
                        DifficultyLevel.INTERMEDIO, "Grafos")));
    }

    @Test
    void aTitleOrTopicThatExistsIsADirectMatchWithoutSuggestions() {
        BibliographySearchResponse response = service.search("manual GRAFOS", 9);

        assertThat(response.status()).isEqualTo(BibliographySearchStatus.OK);
        assertThat(response.direct()).extracting(r -> r.documentId()).containsExactly("graphs");
        assertThat(response.related()).isEmpty();
    }

    @Test
    void aNameThatDoesNotExistShowsNothingUnrelatedAndSaysTheSearchCouldNotBeCompleted() {
        BibliographySearchResponse response = service.search("Zzyzx Qwvbn", 9);

        assertThat(response.status()).isEqualTo(BibliographySearchStatus.NOT_FOUND);
        assertThat(response.direct()).isEmpty();
        assertThat(response.related()).isEmpty();
        assertThat(response.message()).startsWith("La búsqueda no pudo completarse").contains("Zzyzx Qwvbn");
    }

    @Test
    void aKnownTopicWithoutMaterialProposesRelatedTopicsAndExplainsTheRelationWithTheChallenge() {
        BibliographySearchResponse response = service.search("Constructivos", 9);

        assertThat(response.status()).isEqualTo(BibliographySearchStatus.RELATED);
        assertThat(response.direct()).isEmpty();
        assertThat(response.related()).extracting(r -> r.documentId()).containsExactly("greedy");
        assertThat(response.related().get(0).relatedTopic()).isEqualTo("Algoritmos voraces");
        assertThat(response.related().get(0).reason()).contains("Algoritmos voraces", "Programación dinámica",
                "Mochila");
        assertThat(response.message()).contains("No hay coincidencias directas");
    }

    @Test
    void aTermOnlyMentionedInsideADocumentIsASuggestionNotADirectMatch() {
        BibliographySearchResponse response = service.search("dijkstra", 9);

        assertThat(response.status()).isEqualTo(BibliographySearchStatus.RELATED);
        assertThat(response.direct()).isEmpty();
        assertThat(response.related()).extracting(r -> r.documentId()).containsExactly("greedy");
        assertThat(response.related().get(0).reason()).contains("contenido", "Mochila");
    }

    @Test
    void withoutAProblemTheSearchStillWorks() {
        assertThat(service.search("grafos", null).direct()).extracting(r -> r.documentId()).containsExactly("graphs");
    }

    @Test
    void theQueryNeedsBetweenTwoAndAHundredCharacters() {
        for (String query : new String[] {null, " ", "a", "x".repeat(101)}) {
            assertThatThrownBy(() -> service.search(query, null)).isInstanceOf(FieldValidationException.class);
        }
    }

    @Test
    void onlyAnActiveCoachSearches() {
        user.setRole(Role.PRACTICANTE);
        assertThatThrownBy(() -> service.search("grafos", null)).isInstanceOf(ForbiddenException.class);
    }

    @Test
    void anUnknownProblemIsNotFound() {
        when(problems.findSummariesByIds(any())).thenReturn(List.of());
        assertThatThrownBy(() -> service.search("grafos", 4)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void aStoreFailureIsReportedSoTheCoachCanRetry() {
        repository.storeDown = true;
        assertThatThrownBy(() -> service.search("grafos", null)).isInstanceOf(KnowledgeUnavailableException.class);
    }

    @Test
    void theTitleOfALibraryDocumentCanBeLookedUp() {
        assertThat(service.libraryTitle("graphs")).contains("Manual de grafos");
        assertThat(service.libraryTitle("nada")).isEmpty();
    }
}
