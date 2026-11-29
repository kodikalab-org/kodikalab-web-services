package com.kodika.kodikalab.agent.app.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.kodika.kodikalab.agent.app.dto.ProblemInfo;
import com.kodika.kodikalab.agent.app.dto.ResponseData;
import com.kodika.kodikalab.problems.codeforces.CodeforcesProblemCatalog;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.profiles.practitioner.PractitionerLevel;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesClient;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesProblem;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesSubmission;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesUnavailableException;
import com.kodika.kodikalab.recommendations.PracticeRecommendationService;
import com.kodika.kodikalab.recommendations.PractitionerTrainingService;
import com.kodika.kodikalab.recommendations.PractitionerTrainingService.Training;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import tools.jackson.databind.json.JsonMapper;

/** S6 and S7, through the same callback interface the model uses. */
class PracticeToolsTests {
    private final CurrentUserResolver currentUser = mock(CurrentUserResolver.class);
    private final PractitionerTrainingService training = mock(PractitionerTrainingService.class);
    private final CodeforcesProblemCatalog catalog = mock(CodeforcesProblemCatalog.class);
    private final CodeforcesClient codeforces = mock(CodeforcesClient.class);
    private final com.kodika.kodikalab.recommendations.CodeforcesProfileSummaryService summaries =
            mock(com.kodika.kodikalab.recommendations.CodeforcesProfileSummaryService.class);
    private final ToolCallback[] callbacks = ToolCallbacks.from(new PracticeTools(currentUser,
            new PracticeRecommendationService(training, catalog, codeforces,
                    com.kodika.kodikalab.recommendations.CandidateSampler.first()), summaries));
    private final ToolCallback practice = callback("recommendPractice");
    private final ResponseData data = new ResponseData();
    private final User user = mock(User.class);

    @BeforeEach
    void practitionerRated1200() {
        when(user.getId()).thenReturn(5);
        when(user.getRole()).thenReturn(Role.PRACTICANTE);
        when(user.getStatus()).thenReturn(UserStatus.ACTIVO);
        when(currentUser.currentUser()).thenReturn(user);
        profile(1200, "tourist_x", List.of());
        history(solved(1, "A"), solved(10, "A"), solved(11, "A"), solved(12, "A"), solved(13, "A"));
        when(catalog.problems()).thenReturn(List.of(
                cf(1, "A", "Solved graph", 1200, "graphs"), cf(2, "A", "Graph easy", 1200, "graphs"),
                cf(3, "A", "Graph hard", 1500, "graphs"), cf(4, "A", "Too hard", 1600, "graphs"),
                cf(5, "A", "Too easy", 900, "graphs"), cf(6, "A", "Dp one", 1300, "dp")));
    }

    @Test
    void theModelOnlySeesConversationalParameters() {
        assertThat(practice.getToolDefinition().name()).isEqualTo("recommendPractice");
        assertThat(practice.getToolDefinition().inputSchema())
                .contains("goal", "topic", "minDifficulty", "maxDifficulty")
                .doesNotContain("userId").doesNotContain("handle").doesNotContain("teamId").doesNotContain("context");
    }

    @Test
    void practiceStartsAtTheUsersRatingAndExcludesSolvedProblems() {
        String result = call("{\"goal\":\"PRACTICE\",\"topic\":\"Grafos\"}");

        assertThat(result).contains("\"status\":\"OK\"", "C1 | Grafos | 1200 | Graph easy")
                .doesNotContain("tourist_x", "codeforces.com");
        assertThat(problems()).extracting(ProblemInfo::title, ProblemInfo::topic, ProblemInfo::source,
                        ProblemInfo::stage)
                .containsExactly(tuple("Graph easy", "Grafos", "CODEFORCES", null),
                        tuple("Graph hard", "Grafos", "CODEFORCES", null));
        assertThat(problems().getFirst().url()).isEqualTo("https://codeforces.com/problemset/problem/2/A");
        assertThat(problems().getFirst().reason()).contains("Grafos", "1200", "no aparece");
        assertThat(JsonMapper.builder().build().writeValueAsString(problems().getFirst())).doesNotContain("stage");
        verify(codeforces, times(1)).findHistory("tourist_x", 5000);
    }

    @Test
    void theTopicsToReinforceAreUsedWhenNoTopicIsRequested() {
        profile(1200, "tourist_x", List.of("Programación dinámica"));

        call("{}");

        assertThat(problems()).extracting(ProblemInfo::title, ProblemInfo::topic)
                .containsExactly(tuple("Dp one", "Programación dinámica"));
    }

    @Test
    void topicsToReinforceWithoutAMatchFallBackToEveryTopicAndSaySo() {
        profile(1200, "tourist_x", List.of("Tema propio del coach"));

        String result = call("{}");

        assertThat(result).contains("Tema propio del coach");
        assertThat(problems()).extracting(ProblemInfo::title).contains("Graph easy", "Dp one");
    }

    @Test
    void aRequestedRangeWins() {
        call("{\"topic\":\"Grafos\",\"minDifficulty\":1550,\"maxDifficulty\":1700}");

        assertThat(problems()).extracting(ProblemInfo::title).containsExactly("Too hard");
    }

    @Test
    void anUnknownTopicInventsNothing() {
        String result = call("{\"topic\":\"Astrología\"}");

        assertThat(result).contains("INSUFFICIENT_DATA", "Astrología");
        assertThat(problems()).isNull();
    }

    @Test
    void contestPreparationBuildsThreeStagesWithUpToTwoProblemsEach() {
        List<CodeforcesProblem> bank = new ArrayList<>();
        int contest = 100;
        for (int rating : new int[] {900, 1000, 1000, 1100, 1100, 1200, 1300, 1300, 1350, 1400, 1500, 1500, 1600}) {
            bank.add(cf(contest++, "A", "R" + rating + "-" + contest, rating, "graphs"));
        }
        when(catalog.problems()).thenReturn(bank);

        call("{\"goal\":\"CONTEST\"}");

        assertThat(problems()).extracting(ProblemInfo::stage, ProblemInfo::difficulty)
                .containsExactly(tuple("WARMUP", "1000"), tuple("WARMUP", "1100"), tuple("LEVEL", "1200"),
                        tuple("LEVEL", "1300"), tuple("CHALLENGE", "1400"), tuple("CHALLENGE", "1500"));
    }

    @Test
    void anEmptyStageIsReportedInsteadOfFilled() {
        String result = call("{\"goal\":\"CONTEST\",\"topic\":\"Grafos\"}");

        assertThat(result).contains("calentamiento");
        assertThat(problems()).extracting(ProblemInfo::stage).containsOnly("LEVEL", "CHALLENGE");
    }

    @Test
    void withoutAHandleItSaysSoAndNeverAsksCodeforcesForHistory() {
        profile(null, null, List.of());

        String result = call("{\"topic\":\"Grafos\"}");

        assertThat(result).contains("usuario de Codeforces");
        assertThat(problems()).extracting(ProblemInfo::title).containsExactly("Solved graph", "Graph easy", "Graph hard");
        assertThat(problems().getFirst().reason()).doesNotContain("no aparece");
        verifyNoInteractions(codeforces);
    }

    @Test
    void withoutRatingTheMedianOfEnoughSolvedProblemsIsUsed() {
        profile(null, "tourist_x", List.of());
        history(solved(50, "A", 1400), solved(51, "A", 1500), solved(52, "A", 1500), solved(53, "A", 1500),
                solved(54, "A", 1900));

        call("{\"topic\":\"Grafos\"}");

        assertThat(problems()).extracting(ProblemInfo::title).containsExactly("Graph hard", "Too hard");
    }

    @Test
    void littleHistoryIsReported() {
        history(solved(1, "A"));

        assertThat(call("{\"topic\":\"Grafos\"}")).contains("historial", "1 problema");
        assertThat(problems()).extracting(ProblemInfo::title).doesNotContain("Solved graph");
    }

    @Test
    void ifTheHistoryCannotBeReadItIsReportedAndNothingIsClaimedAboutSolvedProblems() {
        when(codeforces.findHistory("tourist_x", 5000)).thenThrow(new CodeforcesUnavailableException());

        String result = call("{\"topic\":\"Grafos\"}");

        assertThat(result).contains("\"status\":\"OK\"", "No se pudo consultar tu historial").doesNotContain("tourist_x");
        assertThat(problems().getFirst().reason()).doesNotContain("no aparece");
    }

    @Test
    void withoutTheCodeforcesCatalogNothingIsProposed() {
        when(catalog.problems()).thenThrow(new CodeforcesUnavailableException());

        assertThat(call("{}")).contains("INSUFFICIENT_DATA", "Codeforces");
        assertThat(problems()).isNull();
    }

    @Test
    void aContestWithoutAnyReferenceAsksForARangeInsteadOfInventingARating() {
        when(training.training(any(), any())).thenReturn(new Training(null, null, null, null, List.of()));

        assertThat(call("{\"goal\":\"CONTEST\"}")).contains("INSUFFICIENT_DATA", "dificultad");
        assertThat(problems()).isNull();
    }

    @Test
    void anInvalidRangeIsDenied() {
        assertThat(call("{\"minDifficulty\":1500,\"maxDifficulty\":1000}")).contains("DENIED");
    }

    @Test
    void aCoachIsDeniedBeforeAnythingIsRead() {
        when(user.getRole()).thenReturn(Role.COACH);

        assertThat(call("{}")).contains("DENIED");
        verifyNoInteractions(training, codeforces);
        verify(catalog, never()).problems();
    }

    @Test
    void theSelectionSchemaOnlyTakesCandidateKeysAndReasons() {
        assertThat(callback("selectProblems").getToolDefinition().inputSchema())
                .contains("selections", "key", "reason")
                .doesNotContain("stage").doesNotContain("userId").doesNotContain("handle").doesNotContain("url");
    }

    @Test
    void theModelChoosesAndExplainsAmongJavasCandidates() {
        call("{\"topic\":\"Grafos\"}");

        String result = select("{\"key\":\"C2\",\"reason\":\"Te reta un poco\"},{\"key\":\"C99\"}");

        assertThat(result).contains("\"status\":\"OK\"", "C99");
        assertThat(problems()).singleElement().satisfies(problem -> {
            assertThat(problem.title()).isEqualTo("Graph hard");
            assertThat(problem.difficulty()).isEqualTo("1500");
            assertThat(problem.reason()).contains("dificultad 1500").endsWith("Te reta un poco");
        });
    }

    @Test
    void aSelectionWithoutValidKeysKeepsJavasDefaultPicks() {
        call("{\"topic\":\"Grafos\"}");

        assertThat(select("{\"key\":\"C99\"}")).contains("DENIED", "C99");
        assertThat(problems()).extracting(ProblemInfo::title).containsExactly("Graph easy", "Graph hard");
    }

    @Test
    void thereAreAtMostFifteenCandidatesWithAndWithoutATopic() {
        List<CodeforcesProblem> bank = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            bank.add(cf(200 + i, "A", "P" + i, 1200 + i, "graphs"));
        }
        when(catalog.problems()).thenReturn(bank);

        assertThat(call("{\"topic\":\"Grafos\"}")).contains("C15 |").doesNotContain("C16 |");
        assertThat(problems()).hasSize(3);
        assertThat(call("{}")).contains("C15 |").doesNotContain("C16 |");
        assertThat(problems()).hasSize(6);
    }

    @Test
    void inAContestJavaDecidesTheStageAndAllowsTwoPerStage() {
        List<CodeforcesProblem> bank = new ArrayList<>();
        int contest = 300;
        for (int rating : new int[] {1000, 1000, 1050, 1200, 1200, 1250, 1400, 1400, 1450}) {
            bank.add(cf(contest++, "A", "P" + contest, rating, "graphs"));
        }
        when(catalog.problems()).thenReturn(bank);
        assertThat(call("{\"goal\":\"CONTEST\"}")).contains("C9 |", "WARMUP").doesNotContain("C10 |");

        // Three warm-up keys: only two fit. A stage the model skips keeps Java's picks.
        String result = select("{\"key\":\"C3\"},{\"key\":\"C2\"},{\"key\":\"C1\"},"
                + "{\"key\":\"C6\",\"stage\":\"WARMUP\"}");

        assertThat(result).contains("C1");
        assertThat(problems()).extracting(ProblemInfo::stage, ProblemInfo::difficulty)
                .containsExactly(tuple("WARMUP", "1000"), tuple("WARMUP", "1050"), tuple("LEVEL", "1250"),
                        tuple("CHALLENGE", "1400"), tuple("CHALLENGE", "1400"));
    }

    @Test
    void aCoachCannotSelectPracticeProblems() {
        call("{\"topic\":\"Grafos\"}");
        when(user.getRole()).thenReturn(Role.COACH);

        assertThat(select("{\"key\":\"C1\"}")).contains("DENIED");
        assertThat(problems()).hasSize(2);
    }

    @Test
    void aHistoryCutAtTheLimitNeverClaimsToBeComplete() {
        history(java.util.Collections.nCopies(5000, solved(1, "A")).toArray(CodeforcesSubmission[]::new));

        String result = call("{\"topic\":\"Grafos\"}");

        assertThat(result).contains("5000 envíos más recientes");
        assertThat(problems()).extracting(ProblemInfo::title).doesNotContain("Solved graph");
        assertThat(problems().getFirst().reason()).contains("5000 envíos más recientes")
                .doesNotContain("no aparece entre tus problemas aceptados");
    }

    @Test
    void withoutRatingOrHistoryTheDeclaredLevelSetsTheRangeAndSaysSo() {
        profile(null, null, List.of());

        String result = call("{\"topic\":\"Grafos\"}");

        assertThat(result).contains("nivel declarado", "1200");
        assertThat(problems()).extracting(ProblemInfo::difficulty).containsExactly("1200", "1200", "1500");
    }

    @Test
    void realDataWinsOverTheDeclaredLevel() {
        profile(1500, "tourist_x", List.of());

        assertThat(call("{\"topic\":\"Grafos\"}")).doesNotContain("nivel declarado");
        assertThat(problems()).extracting(ProblemInfo::title).containsExactly("Graph hard", "Too hard");
    }

    @Test
    void theProfileGoalMovesThePracticeRange() {
        goal("Clasificar a competencias");
        assertThat(call("{\"topic\":\"Grafos\"}")).contains("Clasificar a competencias");
        assertThat(problems()).extracting(ProblemInfo::title).containsExactly("Graph hard", "Too hard");

        goal("Aprender por diversión");
        call("{\"topic\":\"Grafos\"}");
        assertThat(problems()).extracting(ProblemInfo::difficulty).containsExactly("1200");

        goal("Mejorar mi nivel");
        assertThat(call("{\"topic\":\"Grafos\"}")).doesNotContain("objetivo");
        assertThat(problems()).extracting(ProblemInfo::title).containsExactly("Graph easy", "Graph hard");
    }

    @Test
    void aRequestedRangeIgnoresTheGoal() {
        goal("Clasificar a competencias");

        assertThat(call("{\"topic\":\"Grafos\",\"minDifficulty\":900,\"maxDifficulty\":1000}"))
                .doesNotContain("objetivo");
        assertThat(problems()).extracting(ProblemInfo::title).containsExactly("Too easy");
    }

    @Test
    void theProfileToolTakesNoParametersSoTheModelCannotAskForSomeoneElse() {
        assertThat(callback("getCodeforcesProfile").getToolDefinition().inputSchema())
                .doesNotContain("handle").doesNotContain("userId").doesNotContain("context");
    }

    @Test
    void theProfileSummaryReachesTheModelAndShowsAChart() {
        when(summaries.summary(user)).thenReturn(new com.kodika.kodikalab.recommendations
                .CodeforcesProfileSummaryService.Summary(List.of("Problemas resueltos: 4"),
                List.of(new com.kodika.kodikalab.recommendations.CodeforcesProfileSummaryService.Bucket("Hasta 999", 4)),
                List.of("Aviso de prueba")));

        String result = profileSummary();

        assertThat(result).contains("\"status\":\"OK\"", "Problemas resueltos: 4", "Aviso de prueba");
        var chart = data.toResponse("c-1", "practice", "text").chart();
        assertThat(chart.labels()).containsExactly("Hasta 999");
        assertThat(chart.values()).containsExactly(java.math.BigDecimal.valueOf(4));
        assertThat(chart.unit()).isEqualTo(" resueltos");
    }

    @Test
    void withoutAReadableProfileThereIsNoChartAndTheReasonIsGiven() {
        when(summaries.summary(user)).thenReturn(new com.kodika.kodikalab.recommendations
                .CodeforcesProfileSummaryService.Summary(List.of(), List.of(), List.of("No se pudo consultar")));

        assertThat(profileSummary()).contains("INSUFFICIENT_DATA", "No se pudo consultar");
        assertThat(data.toResponse("c-1", "practice", "text").chart()).isNull();
    }

    @Test
    void aCoachCannotReadAPractitionerProfileSummary() {
        when(user.getRole()).thenReturn(Role.COACH);

        assertThat(profileSummary()).contains("DENIED");
        verifyNoInteractions(summaries);
    }

    private String profileSummary() {
        return callback("getCodeforcesProfile").call("{}",
                new ToolContext(Map.of(ResponseData.CONTEXT_KEY, data)));
    }

    private void goal(String goal) {
        when(training.training(any(), any())).thenReturn(
                new Training(PractitionerLevel.INTERMEDIO, 1200, goal, "tourist_x", List.of()));
    }

    private ToolCallback callback(String name) {
        for (ToolCallback candidate : callbacks) {
            if (candidate.getToolDefinition().name().equals(name)) {
                return candidate;
            }
        }
        throw new AssertionError("Missing tool " + name);
    }

    private String select(String selections) {
        return callback("selectProblems").call("{\"selections\":[" + selections + "]}",
                new ToolContext(Map.of(ResponseData.CONTEXT_KEY, data)));
    }

    private List<ProblemInfo> problems() {
        return data.toResponse("c-1", "practice", "text").problems();
    }

    private String call(String input) {
        Map<String, Object> context = new HashMap<>();
        context.put(ResponseData.CONTEXT_KEY, data);
        return practice.call(input, new ToolContext(context));
    }

    private void profile(Integer rating, String handle, List<String> topics) {
        when(training.training(any(), any()))
                .thenReturn(new Training(PractitionerLevel.INTERMEDIO, rating, null, handle, topics));
    }

    private void history(CodeforcesSubmission... submissions) {
        when(codeforces.findHistory("tourist_x", 5000)).thenReturn(List.of(submissions));
    }

    private static CodeforcesSubmission solved(int contest, String index) {
        return solved(contest, index, 1200);
    }

    private static CodeforcesSubmission solved(int contest, String index, int rating) {
        return new CodeforcesSubmission(1, contest, index, rating, "OK");
    }

    private static CodeforcesProblem cf(int contest, String index, String name, int rating, String tag) {
        return new CodeforcesProblem(contest, index, name, rating, List.of(tag));
    }
}
