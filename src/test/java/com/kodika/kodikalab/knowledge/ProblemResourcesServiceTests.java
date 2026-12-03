package com.kodika.kodikalab.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.kodika.kodikalab.assignments.AssignedProblemsService;
import com.kodika.kodikalab.assignments.dto.AssignedProblemResponse;
import com.kodika.kodikalab.assignments.dto.AssignedProblemsQuery;
import com.kodika.kodikalab.assignments.dto.AssignedProblemsResponse;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.competitions.competitionproblem.CompetitionProblemService;
import com.kodika.kodikalab.competitions.competitionproblem.dto.AssignmentView;
import com.kodika.kodikalab.knowledge.dto.ResourcesForProblemResponse;
import com.kodika.kodikalab.knowledge.dto.ResourcesStatus;
import com.kodika.kodikalab.problems.problem.SourcePlatform;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ProblemResourcesServiceTests {
    private final InMemoryKnowledgeRepository repository = new InMemoryKnowledgeRepository();
    private final AssignedProblemsService assigned = mock(AssignedProblemsService.class);
    private final CompetitionProblemService competitionProblems = mock(CompetitionProblemService.class);
    private final KnowledgeSearchService search = new KnowledgeSearchService(repository, new FaqCatalog(),
            new FaqIndexer(repository, new FaqCatalog()), KnowledgeTestData.PROPERTIES);
    private final ProblemResourcesService service = new ProblemResourcesService(assigned, competitionProblems, search,
            repository, KnowledgeTestData.PROPERTIES);

    private static AssignmentView view(int teamId) {
        return new AssignmentView(55, 9, "A", 1, null, null, 3, teamId, "Contest", null, null, null, 300, null, 60, null);
    }

    private static AssignedProblemResponse assignment(String difficulty, String... topics) {
        return new AssignedProblemResponse(55, "A", 1, null, null, null, new AssignedProblemResponse.ProblemInfo(9,
                "Mochila", "https://x", SourcePlatform.CODEFORCES, "1A", difficulty, 1000, 256, List.of(topics)), null,
                null, null);
    }

    private void problem(String difficulty, String... topics) {
        when(assigned.list(any(AssignedProblemsQuery.class))).thenReturn(new AssignedProblemsResponse(12, 1,
                List.of(assignment(difficulty, topics))));
    }

    @BeforeEach
    void setUp() {
        when(competitionProblems.findViewById(55)).thenReturn(Optional.of(view(12)));
        problem("1400", "Programación dinámica");
        repository.add(List.of(
                KnowledgeTestData.resource("dp", "Guía de DP", "programacion dinamica y mochila", DifficultyLevel.INTERMEDIO,
                        "Programación dinámica"),
                KnowledgeTestData.resource("dp-hard", "DP avanzada", "programacion dinamica sobre bitmasks",
                        DifficultyLevel.AVANZADO, "Programación dinámica"),
                KnowledgeTestData.resource("greedy", "Voraces", "algoritmos voraces y ordenamiento",
                        DifficultyLevel.INTERMEDIO, "Algoritmos voraces")));
    }

    @Test
    void directResourcesShareTheTopicWithinTheLevelWindowAndNothingIsRelated() {
        ResourcesForProblemResponse response = service.forProblem(55, 12);

        assertThat(response.status()).isEqualTo(ResourcesStatus.OK);
        assertThat(response.problem().title()).isEqualTo("Mochila");
        assertThat(response.problem().topics()).containsExactly("Programación dinámica");
        assertThat(response.problem().difficulty()).isEqualTo("INTERMEDIO");
        assertThat(response.direct()).extracting(r -> r.documentId()).containsExactlyInAnyOrder("dp", "dp-hard");
        assertThat(response.related()).isEmpty();
    }

    @Test
    void aBeginnerProblemDoesNotGetAnAdvancedResourceAsDirect() {
        problem("800", "Programación dinámica");

        ResourcesForProblemResponse response = service.forProblem(55, 12);

        assertThat(response.problem().difficulty()).isEqualTo("PRINCIPIANTE");
        assertThat(response.direct()).extracting(r -> r.documentId()).containsExactly("dp");
    }

    @Test
    void withoutDirectResourcesItProposesRelatedTopicsAndExplainsTheRelation() {
        problem("1400", "Programación dinámica");
        repository.chunks.removeIf(chunk -> chunk.getMetadata().get("documentId").toString().startsWith("dp"));

        ResourcesForProblemResponse response = service.forProblem(55, 12);

        assertThat(response.status()).isEqualTo(ResourcesStatus.NO_DIRECT_MATCH);
        assertThat(response.direct()).isEmpty();
        assertThat(response.related()).hasSize(1);
        assertThat(response.related().get(0).documentId()).isEqualTo("greedy");
        assertThat(response.related().get(0).relatedTopic()).isEqualTo("Algoritmos voraces");
        assertThat(response.related().get(0).reason()).contains("Algoritmos voraces", "Programación dinámica")
                .contains("no trata directamente");
    }

    @Test
    void whenNothingIsDirectOrRelatedTheStatusStillSaysNoDirectMatch() {
        problem("1400", "Geometría");

        ResourcesForProblemResponse response = service.forProblem(55, 12);

        assertThat(response.status()).isEqualTo(ResourcesStatus.NO_DIRECT_MATCH);
        assertThat(response.direct()).isEmpty();
        assertThat(response.related()).isEmpty();
        assertThat(response.message()).isNotBlank();
    }

    @Test
    void aProblemWithoutTopicsHasNoContextSoNothingUnrelatedIsShown() {
        problem("1400");

        ResourcesForProblemResponse response = service.forProblem(55, 12);

        assertThat(response.status()).isEqualTo(ResourcesStatus.UNAVAILABLE);
        assertThat(response.direct()).isEmpty();
        assertThat(response.related()).isEmpty();
        assertThat(response.message()).contains("temas");
    }

    @Test
    void aProblemWithoutANumericRatingIsNotFilteredByLevelAndSaysSo() {
        problem(null, "Programación dinámica");

        ResourcesForProblemResponse response = service.forProblem(55, 12);

        assertThat(response.problem().difficulty()).isNull();
        assertThat(response.direct()).extracting(r -> r.documentId()).containsExactlyInAnyOrder("dp", "dp-hard");
        assertThat(response.message()).contains("nivel");
    }

    @Test
    void theTeamIsResolvedFromTheAssignmentWhenItIsNotSent() {
        assertThat(service.forProblem(55, null).status()).isEqualTo(ResourcesStatus.OK);
    }

    @Test
    void aTeamThatDoesNotOwnTheAssignmentIsNotFound() {
        assertThatThrownBy(() -> service.forProblem(55, 99)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void aPersonOutsideTheTeamIsRejectedByTheAssignmentsAuthorization() {
        when(assigned.list(any(AssignedProblemsQuery.class))).thenThrow(new ForbiddenException("No pertenece a este equipo"));

        assertThatThrownBy(() -> service.forProblem(55, null)).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.forProblem(55, 12)).isInstanceOf(ForbiddenException.class);
    }

    @Test
    void anUnknownAssignmentIsNotFound() {
        when(competitionProblems.findViewById(77)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.forProblem(77, null)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void whenTheCatalogCannotBeQueriedItIsUnavailableInsteadOfShowingUnrelatedResults() {
        repository.storeDown = true;

        assertThatThrownBy(() -> service.forProblem(55, 12)).isInstanceOf(KnowledgeUnavailableException.class);
    }

    @Test
    void withoutEmbeddingsTheDirectResourcesStillComeFromTheTopicsAndLevel() {
        repository.embeddingsDown = true;

        ResourcesForProblemResponse response = service.forProblem(55, 12);

        assertThat(response.status()).isEqualTo(ResourcesStatus.OK);
        assertThat(response.direct()).extracting(r -> r.documentId()).contains("dp");
    }
}
