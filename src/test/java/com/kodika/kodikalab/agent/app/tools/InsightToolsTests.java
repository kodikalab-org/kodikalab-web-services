package com.kodika.kodikalab.agent.app.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.kodika.kodikalab.agent.app.dto.AgentResponse;
import com.kodika.kodikalab.agent.app.dto.ResponseData;
import com.kodika.kodikalab.analytics.TeamPerformanceSummaryService;
import com.kodika.kodikalab.analytics.TeamTopicReportService;
import com.kodika.kodikalab.analytics.TopicReportDataException;
import com.kodika.kodikalab.analytics.dto.TeamPerformanceSummary;
import com.kodika.kodikalab.analytics.dto.TeamTopicReportResponse;
import com.kodika.kodikalab.analytics.dto.TeamTopicReportResponse.TopicPerformance;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.recommendations.MemberRecommendationService;
import com.kodika.kodikalab.recommendations.MemberRecommendationService.Option;
import com.kodika.kodikalab.recommendations.MemberRecommendationService.Outcome;
import com.kodika.kodikalab.recommendations.ProblemRecommendation;
import com.kodika.kodikalab.recommendations.ProblemRecommendationService;
import com.kodika.kodikalab.recommendations.RecommendationCriteria;
import com.kodika.kodikalab.recommendations.RecommendationResult;
import com.kodika.kodikalab.teams.studygroup.StudyGroupService;
import com.kodika.kodikalab.teams.studygroup.dto.MyTeamResponse;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;

/** Exercises the tool through the same callback interface the model uses. */
class InsightToolsTests {
    private final CurrentUserResolver currentUser = mock(CurrentUserResolver.class);
    private final StudyGroupService groups = mock(StudyGroupService.class);
    private final TeamTopicReportService reports = mock(TeamTopicReportService.class);
    private final ProblemRecommendationService recommendations = mock(ProblemRecommendationService.class);
    private final TeamPerformanceSummaryService summaries = mock(TeamPerformanceSummaryService.class);
    private final MemberRecommendationService members = mock(MemberRecommendationService.class);
    private final ToolCallback[] callbacks =
            ToolCallbacks.from(new InsightTools(currentUser, groups, reports, recommendations, summaries, members));
    private final ToolCallback weakTopics = callback("getWeakTopics");
    private final ToolCallback recommend = callback("recommendProblems");
    private final ResponseData data = new ResponseData();
    private final User user = mock(User.class);

    @BeforeEach
    void coachWithTwoTeams() {
        when(user.getRole()).thenReturn(Role.COACH);
        when(user.getStatus()).thenReturn(UserStatus.ACTIVO);
        when(currentUser.currentUser()).thenReturn(user);
        var teams = List.of(team(7, "Algoritmos Básicos"), team(8, "Grafos Avanzados"));
        when(groups.findMyTeams()).thenReturn(teams);
        when(reports.getReport(any())).thenReturn(report(topic(1, "Grafos", 4, 1, "25.00", true),
                topic(2, "Cadenas", 2, 2, "100.00", false)));
    }

    @Test
    void theModelOnlySeesTheTeamNameParameter() {
        assertThat(weakTopics.getToolDefinition().name()).isEqualTo("getWeakTopics");
        assertThat(weakTopics.getToolDefinition().inputSchema()).contains("teamName")
                .doesNotContain("teamId").doesNotContain("userId").doesNotContain("context");
    }

    @Test
    void usesTheOpenTeamAndLeavesTheFiguresToTheApplication() {
        String result = call("{}", 7);

        verify(reports).getReport(7);
        assertThat(result).contains("\"status\":\"OK\"").contains("Grafos").doesNotContain("Cadenas")
                .doesNotContain("25.00");
        AgentResponse response = data.toResponse("c-1", "insights", "text");
        assertThat(response.chart().labels()).containsExactly("Grafos", "Cadenas");
        assertThat(response.chart().values()).containsExactly(new BigDecimal("25.00"), new BigDecimal("100.00"));
    }

    @Test
    void aNamedTeamWinsOverTheOpenOneIgnoringCaseAndAccents() {
        call("{\"teamName\":\"algoritmos basicos\"}", 8);

        verify(reports).getReport(7);
    }

    @Test
    void asksForTheTeamWhenNoneIsOpenOrNamed() {
        String result = call("{}", null);

        assertThat(result).contains("NEEDS_TEAM").contains("Algoritmos Básicos").contains("Grafos Avanzados");
        verify(reports, never()).getReport(any());
        assertThat(data.toResponse("c-1", "insights", "text").chart()).isNull();
    }

    @Test
    void asksAgainWhenTheNameMatchesNoOwnTeamEvenIfAnotherTeamIsOpen() {
        String result = call("{\"teamName\":\"Equipo ajeno\"}", 7);

        assertThat(result).contains("NEEDS_TEAM");
        verify(reports, never()).getReport(any());
    }

    @Test
    void asksAgainWhenThePartialNameIsAmbiguous() {
        String result = call("{\"teamName\":\"os\"}", null);

        assertThat(result).contains("NEEDS_TEAM");
        verify(reports, never()).getReport(any());
    }

    @Test
    void aPractitionerIsDeniedBeforeAnyTeamIsRead() {
        when(user.getRole()).thenReturn(Role.PRACTICANTE);

        String result = call("{\"teamName\":\"Grafos Avanzados\"}", 7);

        assertThat(result).contains("DENIED");
        verify(groups, never()).findMyTeams();
        verify(reports, never()).getReport(any());
    }

    @Test
    void anOpenTeamOfAnotherCoachIsDeniedByTheService() {
        when(reports.getReport(99)).thenThrow(new ForbiddenException("No tiene autorización"));

        String result = call("{}", 99);

        assertThat(result).contains("DENIED").contains("No tiene autorización");
        assertThat(data.toResponse("c-1", "insights", "text").chart()).isNull();
    }

    @Test
    void insufficientDataIsReportedWithoutInventingTopics() {
        when(reports.getReport(7)).thenThrow(new TopicReportDataException("No se pudo generar un reporte",
                Map.of("members", "No hay integrantes activos")));

        String result = call("{}", 7);

        assertThat(result).contains("INSUFFICIENT_DATA").contains("No hay integrantes activos");
    }

    @Test
    void theRecommendationSchemaOffersFiltersButNoIdentity() {
        assertThat(recommend.getToolDefinition().inputSchema())
                .contains("teamName", "topic", "minDifficulty", "maxDifficulty")
                .doesNotContain("teamId").doesNotContain("userId");
    }

    @Test
    void recommendedProblemsReachTheScreenAndNotTheModelText() {
        var criteria = new RecommendationCriteria(1000, 1200, "Grafos");
        when(recommendations.recommend(7, criteria)).thenReturn(new RecommendationResult(
                report(topic(1, "Grafos", 4, 1, "25.00", true)),
                List.of(new ProblemRecommendation(null, "Shortest path", "https://example.test/p", "Grafos", "1100",
                        ProblemRecommendation.Source.CODEFORCES, "motivo")),
                1000, 1200, List.of()));

        String result = call(recommend, "{\"topic\":\"Grafos\",\"minDifficulty\":1000,\"maxDifficulty\":1200}", 7);

        // The model gets the candidate keys it may choose from, but never the links.
        assertThat(result).contains("\"status\":\"OK\"").contains("C1 | Grafos | 1100 | Shortest path")
                .doesNotContain("https://example.test/p");
        AgentResponse response = data.toResponse("c-1", "insights", "text");
        assertThat(response.problems()).singleElement().satisfies(problem -> {
            assertThat(problem.title()).isEqualTo("Shortest path");
            assertThat(problem.problemId()).isNull();
            assertThat(problem.source()).isEqualTo("CODEFORCES");
        });
        assertThat(response.chart()).isNotNull();
    }

    @Test
    void recommendationsWithoutAPlatformReportShowTheProblemsAndNoChart() {
        when(recommendations.recommend(7, RecommendationCriteria.NONE)).thenReturn(new RecommendationResult(null,
                List.of(new ProblemRecommendation(null, "Shortest path", "https://example.test/p", "Grafos", "1100",
                        ProblemRecommendation.Source.CODEFORCES, "motivo")),
                1000, 1300, List.of("no se basan en resultados de la plataforma")));

        String result = call(recommend, "{}", 7);

        assertThat(result).contains("\"status\":\"OK\"").contains("no se basan en resultados de la plataforma");
        AgentResponse response = data.toResponse("c-1", "insights", "text");
        assertThat(response.problems()).hasSize(1);
        assertThat(response.chart()).isNull();
    }

    @Test
    void theMemberToolTakesWhatWasSaidButNoIdentity() {
        assertThat(callback("recommendForMember").getToolDefinition().inputSchema())
                .contains("memberName", "teamName", "topic", "minDifficulty", "maxDifficulty")
                .doesNotContain("teamId").doesNotContain("userId").doesNotContain("handle");
    }

    @Test
    void problemsForAMemberReachTheScreenAndCanBeChosen() {
        when(members.recommend("Sergio", null, 7, RecommendationCriteria.NONE)).thenReturn(new Outcome(
                MemberRecommendationService.Status.FOUND, List.of(), new RecommendationResult(null,
                List.of(new ProblemRecommendation(null, "Shortest path", "https://example.test/p", "Grafos", "1100",
                        ProblemRecommendation.Source.CODEFORCES, "motivo")),
                1000, 1300, List.of("recomiendo según su nivel declarado"))));

        String result = call(callback("recommendForMember"), "{\"memberName\":\"Sergio\"}", 7);

        assertThat(result).contains("\"status\":\"OK\"").contains("C1 | Grafos").contains("nivel declarado")
                .doesNotContain("https://example.test/p");
        assertThat(data.toResponse("c-1", "insights", "text").problems()).hasSize(1);
    }

    @Test
    void anAmbiguousMemberNameBecomesChoicesWhoseMessagesKeepTheRequest() {
        when(members.recommend("Sergio", 8, 7, new RecommendationCriteria(1000, 1200, "Grafos"))).thenReturn(
                new Outcome(MemberRecommendationService.Status.AMBIGUOUS, List.of(
                        new Option("Sergio Díaz", List.of("Grafos Avanzados")),
                        new Option("Sergio Pérez", List.of("Grafos Avanzados"))), null));

        String result = call(callback("recommendForMember"), "{\"memberName\":\"Sergio\",\"teamName\":"
                + "\"Grafos Avanzados\",\"topic\":\"Grafos\",\"minDifficulty\":1000,\"maxDifficulty\":1200}", 7);

        assertThat(result).contains("INSUFFICIENT_DATA").doesNotContain("Pérez").doesNotContain("Díaz");
        var choices = data.toResponse("c-1", "insights", "text").choices();
        assertThat(choices.options()).extracting(com.kodika.kodikalab.agent.app.dto.ChoicesInfo.Option::label)
                .containsExactly("Sergio Díaz", "Sergio Pérez");
        assertThat(choices.options().getFirst().message()).isEqualTo("Recomiéndame problemas para el integrante "
                + "«Sergio Díaz» del grupo «Grafos Avanzados», sobre el tema Grafos, con dificultad entre 1000 y 1200");
        assertThat(choices.options().getFirst().detail()).isEqualTo("Grupo: Grafos Avanzados");
    }

    @Test
    void anUnknownMemberIsDeniedWithoutSayingWhetherThePersonExists() {
        when(members.recommend("Ajeno", null, null, RecommendationCriteria.NONE)).thenReturn(
                new Outcome(MemberRecommendationService.Status.NOT_FOUND, List.of(), null));

        String result = call(callback("recommendForMember"), "{\"memberName\":\"Ajeno\"}", null);

        assertThat(result).contains("DENIED").contains("integrante activo con ese nombre en tus grupos");
        assertThat(data.toResponse("c-1", "insights", "text").problems()).isNull();
    }

    @Test
    void aPractitionerAndAnUnknownTeamNameNeverReachTheMemberSearch() {
        String unknownTeam = call(callback("recommendForMember"),
                "{\"memberName\":\"Sergio\",\"teamName\":\"Equipo ajeno\"}", 7);
        when(user.getRole()).thenReturn(Role.PRACTICANTE);
        String practitioner = call(callback("recommendForMember"), "{\"memberName\":\"Sergio\"}", 7);

        assertThat(unknownTeam).contains("NEEDS_TEAM");
        assertThat(practitioner).contains("DENIED");
        verifyNoInteractions(members);
    }

    @Test
    void theSelectionSchemaOnlyTakesCandidateKeysAndReasons() {
        assertThat(callback("selectProblems").getToolDefinition().inputSchema())
                .contains("selections", "key", "reason")
                .doesNotContain("teamId").doesNotContain("userId").doesNotContain("problemId").doesNotContain("url");
    }

    @Test
    void withoutASelectionJavaDefaultPicksReachTheScreen() {
        offerThreeCandidates();

        call(recommend, "{}", 7);

        assertThat(data.toResponse("c-1", "insights", "text").problems()).extracting(p -> p.title())
                .containsExactly("One", "Two");
    }

    @Test
    void theModelChoosesAmongTheCandidatesAndTheCardsKeepJavasData() {
        offerThreeCandidates();
        call(recommend, "{}", 7);

        String result = call(callback("selectProblems"),
                "{\"selections\":[{\"key\":\"c3\",\"reason\":\"Refuerza BFS\"}]}", 7);

        assertThat(result).contains("\"status\":\"OK\"");
        assertThat(data.toResponse("c-1", "insights", "text").problems()).singleElement().satisfies(problem -> {
            assertThat(problem.title()).isEqualTo("Three");
            assertThat(problem.problemId()).isEqualTo(3);
            assertThat(problem.difficulty()).isEqualTo("1300");
            assertThat(problem.reason()).isEqualTo("motivo 3 Refuerza BFS");
        });
    }

    @Test
    void keysThatAreNotCandidatesAreRejected() {
        offerThreeCandidates();
        call(recommend, "{}", 7);

        String result = call(callback("selectProblems"),
                "{\"selections\":[{\"key\":\"C9\",\"reason\":\"x\"},{\"key\":\"C2\"}]}", 7);

        assertThat(result).contains("C9");
        assertThat(data.toResponse("c-1", "insights", "text").problems()).extracting(p -> p.title())
                .containsExactly("Two");
    }

    @Test
    void aSelectionWithoutAnyValidKeyKeepsTheDefaultPicks() {
        offerThreeCandidates();
        call(recommend, "{}", 7);

        String result = call(callback("selectProblems"), "{\"selections\":[{\"key\":\"C9\"}]}", 7);

        assertThat(result).contains("DENIED").contains("C9");
        assertThat(data.toResponse("c-1", "insights", "text").problems()).extracting(p -> p.title())
                .containsExactly("One", "Two");
    }

    @Test
    void aSelectionBeforeAnyRecommendationAddsNoCards() {
        String result = call(callback("selectProblems"), "{\"selections\":[{\"key\":\"C1\"}]}", 7);

        assertThat(result).contains("DENIED");
        assertThat(data.toResponse("c-1", "insights", "text").problems()).isNull();
    }

    private void offerThreeCandidates() {
        var one = candidate(1, "One");
        var two = candidate(2, "Two");
        var three = candidate(3, "Three");
        when(recommendations.recommend(7, RecommendationCriteria.NONE)).thenReturn(new RecommendationResult(
                report(topic(1, "Grafos", 4, 1, "25.00", true)), List.of(one, two), 1000, 1300, List.of(),
                List.of(one, two, three)));
    }

    private static ProblemRecommendation candidate(int id, String title) {
        return new ProblemRecommendation(id, title, "https://example.test/" + id, "Grafos", "1" + id + "00",
                ProblemRecommendation.Source.CATALOG, "motivo " + id);
    }

    @Test
    void withoutOptionsTheReasonIsReturnedAndNoProblemCardsAreShown() {
        when(recommendations.recommend(7, RecommendationCriteria.NONE)).thenReturn(new RecommendationResult(
                report(topic(1, "Grafos", 4, 1, "25.00", true)), List.of(), null, null,
                List.of("No hay problemas adecuados")));

        String result = call(recommend, "{}", 7);

        assertThat(result).contains("INSUFFICIENT_DATA").contains("No hay problemas adecuados");
        assertThat(data.toResponse("c-1", "insights", "text").problems()).isNull();
    }

    @Test
    void recommendationsAreDeniedForAnotherCoachsTeam() {
        when(recommendations.recommend(99, RecommendationCriteria.NONE))
                .thenThrow(new ForbiddenException("No tiene autorización"));

        assertThat(call(recommend, "{}", 99)).contains("DENIED");
    }

    @Test
    void summaryToolUsesTheServiceAndPassesTheDataThroughKeepingTheSplit() {
        when(summaries.getSummary(7)).thenReturn(new TeamPerformanceSummary(7, "Algoritmos Básicos",
                java.time.OffsetDateTime.parse("2026-12-03T10:00:00Z"), null,
                TeamPerformanceSummary.Status.LIMITED_ACTIVITY,
                new TeamPerformanceSummary.Metrics(3, 4, 2, new BigDecimal("50.00"), 1, null),
                List.of(), List.of(new TeamPerformanceSummary.TopicInsight("Grafos", "cobertura 25%")),
                List.of("Resolvió 2 de 4"), List.of("Solo hay 1 competencia finalizada"),
                List.of("Resultado oficial de la última competencia")));

        String result = call(callback("summarizeTeamPerformance"), "{}", 7);

        verify(summaries).getSummary(7);
        assertThat(result).contains("\"status\":\"OK\"").contains("Por reforzar: Grafos (cobertura 25%)")
                .contains("Confirmado: Resolvió 2 de 4")
                .contains("Requiere más evidencia: Solo hay 1 competencia finalizada")
                .contains("No disponible: Resultado oficial de la última competencia");
    }

    @Test
    void summaryToolWithoutDataSaysInsufficientAndConcludesNothing() {
        when(summaries.getSummary(7)).thenReturn(new TeamPerformanceSummary(7, "Algoritmos Básicos",
                java.time.OffsetDateTime.parse("2026-12-03T10:00:00Z"), null, TeamPerformanceSummary.Status.NO_DATA,
                new TeamPerformanceSummary.Metrics(0, 0, 0, null, 0, null), List.of(), List.of(), List.of(),
                List.of(), List.of("Problemas asignados en competencias finalizadas")));

        String result = call(callback("summarizeTeamPerformance"), "{}", 7);

        assertThat(result).contains("INSUFFICIENT_DATA").contains("No disponible: Problemas asignados")
                .doesNotContain("Fortaleza").doesNotContain("Por reforzar");
    }

    @Test
    void summaryToolDeniesNonOwnersAndPractitionersWithoutReadingData() {
        when(summaries.getSummary(99)).thenThrow(new ForbiddenException("No tiene autorización"));
        assertThat(call(callback("summarizeTeamPerformance"), "{}", 99)).contains("DENIED")
                .contains("No tiene autorización");

        when(user.getRole()).thenReturn(Role.PRACTICANTE);
        assertThat(call(callback("summarizeTeamPerformance"), "{}", 7)).contains("DENIED")
                .contains("Solo el coach del grupo puede consultar su resumen de desempeño")
                .doesNotContain("reporte de temas");
        verify(summaries, never()).getSummary(7);
    }

    @Test
    void summaryToolOnlyExposesTheTeamNameToTheModel() {
        assertThat(callback("summarizeTeamPerformance").getToolDefinition().inputSchema()).contains("teamName")
                .doesNotContain("teamId").doesNotContain("userId");
    }

    private ToolCallback callback(String name) {
        for (ToolCallback candidate : callbacks) {
            if (candidate.getToolDefinition().name().equals(name)) {
                return candidate;
            }
        }
        throw new AssertionError("Missing tool " + name);
    }

    private String call(String input, Integer openTeamId) {
        return call(weakTopics, input, openTeamId);
    }

    private String call(ToolCallback tool, String input, Integer openTeamId) {
        Map<String, Object> context = new HashMap<>();
        context.put(ResponseData.CONTEXT_KEY, data);
        if (openTeamId != null) {
            context.put(ResponseData.TEAM_ID_KEY, openTeamId);
        }
        return tool.call(input, new ToolContext(context));
    }

    private static MyTeamResponse team(int id, String name) {
        return new MyTeamResponse(id, name, null, null, null, null, null, null, null, null, null, null);
    }

    private static TopicPerformance topic(int id, String name, int assigned, int solved, String coverage,
                                          boolean lowest) {
        return new TopicPerformance(id, name, assigned, solved, assigned - solved, 1, 0, new BigDecimal(coverage),
                lowest);
    }

    private static TeamTopicReportResponse report(TopicPerformance... topics) {
        return new TeamTopicReportResponse(7, "metric", "criterion", "explanation", 3, 0, List.of(topics));
    }
}
