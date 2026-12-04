package com.kodika.kodikalab.recommendations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.kodika.kodikalab.analytics.TeamTopicReportService;
import com.kodika.kodikalab.analytics.TopicReportDataException;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfile;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfileService;
import com.kodika.kodikalab.teams.groupmembership.GroupMembershipService;
import com.kodika.kodikalab.teams.groupmembership.MembershipStatus;
import com.kodika.kodikalab.teams.groupmembership.dto.GroupMemberData;
import com.kodika.kodikalab.teams.studygroup.StudyGroupService;
import com.kodika.kodikalab.teams.studygroup.dto.MyTeamResponse;
import com.kodika.kodikalab.analytics.dto.TeamTopicReportResponse;
import com.kodika.kodikalab.analytics.dto.TeamTopicReportResponse.TopicPerformance;
import com.kodika.kodikalab.common.exception.BadRequestException;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.competitions.competition.CompetitionStatus;
import com.kodika.kodikalab.competitions.competitionproblem.CompetitionProblemService;
import com.kodika.kodikalab.competitions.competitionproblem.dto.TeamAssignedProblem;
import com.kodika.kodikalab.competitions.problemresolution.ProblemResolutionService;
import com.kodika.kodikalab.competitions.problemresolution.Verdict;
import com.kodika.kodikalab.competitions.problemresolution.dto.TeamResolutionData;
import com.kodika.kodikalab.problems.codeforces.CodeforcesProblemCatalog;
import com.kodika.kodikalab.problems.problem.ProblemService;
import com.kodika.kodikalab.problems.problem.SourcePlatform;
import com.kodika.kodikalab.problems.problem.dto.ProblemPageResponse;
import com.kodika.kodikalab.problems.problem.dto.ProblemResponse;
import com.kodika.kodikalab.problems.problem.dto.ProblemSearch;
import com.kodika.kodikalab.problems.problem.dto.ProblemSummary;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesProblem;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesUnavailableException;
import com.kodika.kodikalab.recommendations.ProblemRecommendation.Source;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ProblemRecommendationServiceTests {
    private final TeamTopicReportService reports = mock(TeamTopicReportService.class);
    private final CompetitionProblemService assignments = mock(CompetitionProblemService.class);
    private final ProblemResolutionService resolutions = mock(ProblemResolutionService.class);
    private final ProblemService problems = mock(ProblemService.class);
    private final CodeforcesProblemCatalog codeforces = mock(CodeforcesProblemCatalog.class);
    private final TeamSolvedService teamSolved = mock(TeamSolvedService.class);
    private final StudyGroupService groups = mock(StudyGroupService.class);
    private final GroupMembershipService memberships = mock(GroupMembershipService.class);
    private final PractitionerProfileService profiles = mock(PractitionerProfileService.class);
    private final ProblemRecommendationService service = new ProblemRecommendationService(reports, assignments,
            resolutions, problems, codeforces, teamSolved, CandidateSampler.first(), groups, memberships, profiles);
    private final Map<Integer, List<ProblemResponse>> bank = new HashMap<>();

    @BeforeEach
    void teamThatSolvedProblemsRated900And1100() {
        when(teamSolved.solved(7)).thenReturn(TeamSolvedService.TeamSolved.NONE);
        weakTopics(topic(1, "graphs", 4, 1, true), topic(2, "strings", 2, 2, false));
        when(resolutions.findResolutionsByTeamId(7)).thenReturn(List.of(
                resolution(501, Verdict.ACCEPTED), resolution(502, Verdict.ACCEPTED),
                resolution(503, Verdict.WRONG_ANSWER)));
        when(problems.findSummariesByIds(anyCollection())).thenReturn(List.of(summary(501, "900"),
                summary(502, "1100")));
        when(assignments.findAssignedProblemsByTeamId(7)).thenReturn(List.of(
                new TeamAssignedProblem(1, 1, 7, 10, CompetitionStatus.FINALIZADA)));
        when(problems.search(any())).thenAnswer(call -> {
            ProblemSearch search = call.getArgument(0);
            List<ProblemResponse> items = bank.getOrDefault(search.topicId(), List.of());
            return new ProblemPageResponse(items, 0, 100, items.size(), 1);
        });
        when(problems.findIdsBySourceCodes(eq(SourcePlatform.CODEFORCES), anyCollection())).thenReturn(Map.of());
        when(codeforces.problems()).thenReturn(List.of());
    }

    @Test
    void proposesUnassignedProblemsAroundWhatTheTeamAlreadySolved() {
        bank.put(1, List.of(local(10, "Assigned", "1100"), local(11, "Too easy", "800"),
                local(12, "Upper", "1300"), local(13, "Lower", "1000"), local(14, "Too hard", "1301"),
                local(15, "Unrated", null), local(16, "Middle", "1200")));

        var result = service.recommend(7, RecommendationCriteria.NONE);

        // Median of 900 and 1100 is 1000, so the range is 1000 to 1300, easiest first.
        assertThat(result.minDifficulty()).isEqualTo(1000);
        assertThat(result.maxDifficulty()).isEqualTo(1300);
        assertThat(result.problems()).extracting(ProblemRecommendation::title)
                .containsExactly("Lower", "Middle", "Upper");
        assertThat(result.problems().getFirst().reason()).contains("1 de 4").contains("1000").contains("1300");
        verifyNoInteractions(codeforces);
    }

    @Test
    void aRequestedRangeWinsOverTheTeamHistory() {
        bank.put(1, List.of(local(11, "Easy", "800"), local(12, "Hard", "1900")));

        var result = service.recommend(7, new RecommendationCriteria(1800, 2000, null));

        assertThat(result.problems()).extracting(ProblemRecommendation::title).containsExactly("Hard");
        verify(problems, never()).findSummariesByIds(anyCollection());
    }

    @Test
    void anInvalidRequestedRangeIsRejected() {
        assertThatThrownBy(() -> service.recommend(7, new RecommendationCriteria(1500, 1000, null)))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void withoutRatedHistoryEveryProblemIsListedFromEasiestToHardestWithUnratedLast() {
        when(problems.findSummariesByIds(anyCollection())).thenReturn(List.of(summary(501, null)));
        bank.put(1, List.of(local(11, "Unrated", null), local(12, "Hard", "2000"), local(13, "Easy", "800")));

        var result = service.recommend(7, RecommendationCriteria.NONE);

        assertThat(result.minDifficulty()).isNull();
        assertThat(result.problems()).extracting(ProblemRecommendation::title)
                .containsExactly("Easy", "Hard", "Unrated");
    }

    @Test
    void severalEquallyWeakTopicsAreGroupedByTopicAndSortedByDifficultyWithoutRepeating() {
        weakTopics(topic(1, "graphs", 4, 1, true), topic(3, "math", 4, 1, true));
        bank.put(1, List.of(local(21, "Shared", "1200"), local(22, "Graph", "1000")));
        bank.put(3, List.of(local(21, "Shared", "1200"), local(23, "Math", "1100")));

        var result = service.recommend(7, RecommendationCriteria.NONE);

        assertThat(result.problems()).extracting(ProblemRecommendation::topic, ProblemRecommendation::title)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("graphs", "Graph"),
                        org.assertj.core.groups.Tuple.tuple("graphs", "Shared"),
                        org.assertj.core.groups.Tuple.tuple("math", "Math"));
    }

    @Test
    void aNamedTopicReplacesTheWeakestOnes() {
        bank.put(2, List.of(local(31, "String problem", "1000")));

        var result = service.recommend(7, new RecommendationCriteria(null, null, "Strings"));

        assertThat(result.problems()).extracting(ProblemRecommendation::title).containsExactly("String problem");
    }

    @Test
    void aNamedTopicMatchesItsSynonymsInBothDirections() {
        weakTopics(topic(1, "Voraces", 4, 1, true), topic(2, "Greedy", 2, 1, false));
        bank.put(1, List.of(local(41, "Greedy problem", "1000")));
        bank.put(2, List.of(local(42, "Voraz problem", "1000")));

        assertThat(service.recommend(7, new RecommendationCriteria(null, null, "greedy")).problems())
                .extracting(ProblemRecommendation::title).contains("Greedy problem");
        assertThat(service.recommend(7, new RecommendationCriteria(null, null, "Voraz")).problems())
                .extracting(ProblemRecommendation::title).contains("Voraz problem");
    }

    @Test
    void anUnknownTopicIsReportedWithTheTeamTopics() {
        var result = service.recommend(7, new RecommendationCriteria(null, null, "geometry"));

        assertThat(result.problems()).isEmpty();
        assertThat(result.notices()).anyMatch(notice -> notice.contains("geometry") && notice.contains("graphs"));
    }

    @Test
    void aTopicTheTeamNeverHadIsStillRecommendedFromCodeforcesThroughItsSynonym() {
        when(codeforces.problems()).thenReturn(List.of(cf(1, "A", "Polygon", 1100, "geometry"),
                cf(2, "B", "Too hard", 2500, "geometry"), cf(3, "C", "Assigned one", 1200, "geometry"),
                cf(4, "D", "Registered", 1150, "geometry"), cf(5, "E", "Solved by team", 1050, "geometry"),
                cf(6, "F", "Other", 1100, "math")));
        when(problems.findIdsBySourceCodes(eq(SourcePlatform.CODEFORCES), anyCollection()))
                .thenReturn(Map.of("3C", 10, "4D", 55));
        when(teamSolved.solved(7)).thenReturn(new TeamSolvedService.TeamSolved(2, 2, false, false,
                Map.of("5E", 2)));

        var result = service.recommend(7, new RecommendationCriteria(null, null, "Geometría"));

        assertThat(result.candidates()).extracting(ProblemRecommendation::title)
                .containsExactly("Polygon", "Registered");
        assertThat(result.candidates()).extracting(ProblemRecommendation::problemId).containsExactly(null, 55);
        assertThat(result.candidates()).extracting(ProblemRecommendation::source)
                .containsExactly(Source.CODEFORCES, Source.CATALOG);
        assertThat(result.candidates().getFirst().reason()).contains("impórtalo");
        assertThat(result.candidates().get(1).reason()).doesNotContain("impórtalo");
        assertThat(result.candidates()).extracting(ProblemRecommendation::topic).containsOnly("Geometría");
        assertThat(result.notices()).anyMatch(notice -> notice.contains("no tiene actividad")
                && notice.contains("Geometría"));
        assertThat(result.minDifficulty()).isEqualTo(1000);
        assertThat(result.report()).isNotNull();
    }

    @Test
    void anUnseenTopicWithCodeforcesDownSaysSoAndInventsNothing() {
        when(codeforces.problems()).thenThrow(new CodeforcesUnavailableException());

        var result = service.recommend(7, new RecommendationCriteria(null, null, "geometry"));

        assertThat(result.problems()).isEmpty();
        assertThat(result.notices()).anyMatch(notice -> notice.contains("No se pudo consultar Codeforces"));
    }

    @Test
    void aTeamWithoutPlatformHistoryIsServedFromCodeforcesAroundItsMembersRatings() {
        withoutHistory("assignments");
        activeMembers(11, 12, 13);
        rating(11, 1200);
        rating(12, 1400);
        rating(13, 0);
        when(assignments.findAssignedProblemsByTeamId(7)).thenReturn(List.of());
        when(codeforces.problems()).thenReturn(List.of(cf(1, "A", "Low", 1200, "math"),
                cf(2, "B", "Fits", 1300, "graphs"), cf(3, "C", "Top", 1600, "dp"),
                cf(4, "D", "High", 1700, "dp"), cf(5, "E", "Known", 1400, "dp")));
        when(teamSolved.solved(7)).thenReturn(new TeamSolvedService.TeamSolved(3, 2, false, false,
                Map.of("5E", 1)));

        var result = service.recommend(7, RecommendationCriteria.NONE);

        // Median of the two real ratings is 1300.
        assertThat(result.minDifficulty()).isEqualTo(1300);
        assertThat(result.maxDifficulty()).isEqualTo(1600);
        assertThat(result.candidates()).extracting(ProblemRecommendation::title).containsExactly("Fits", "Top");
        assertThat(result.report()).isNull();
        assertThat(result.notices()).anyMatch(notice -> notice.contains("no se basan en resultados de la plataforma"));
        assertThat(result.notices()).anyMatch(notice -> notice.contains("2 de 3"));
        verify(problems, never()).search(any());
    }

    @Test
    void withoutRatingsTheExpectedLevelOfTheTeamIsUsedAndATopicIsHonoured() {
        withoutHistory("resolutions");
        activeMembers(11);
        rating(11, 0);
        expectedLevel("Intermedio");
        when(assignments.findAssignedProblemsByTeamId(7)).thenReturn(List.of());
        when(codeforces.problems()).thenReturn(List.of(cf(1, "A", "Easy graph", 900, "graphs"),
                cf(2, "B", "Fit graph", 1300, "graphs"), cf(3, "C", "Fit math", 1300, "math")));

        var result = service.recommend(7, new RecommendationCriteria(null, null, "grafos"));

        assertThat(result.minDifficulty()).isEqualTo(1200);
        assertThat(result.candidates()).extracting(ProblemRecommendation::title).containsExactly("Fit graph");
        assertThat(result.notices()).anyMatch(notice -> notice.contains("nivel esperado"));
    }

    @Test
    void withoutAnyReferenceTheEasiestComeFirstAndARequestedRangeWins() {
        withoutHistory("members");
        expectedLevel(null);
        when(assignments.findAssignedProblemsByTeamId(7)).thenReturn(List.of());
        when(codeforces.problems()).thenReturn(List.of(cf(1, "A", "Hard", 2000, "dp"), cf(2, "B", "Easy", 800, "dp")));

        assertThat(service.recommend(7, RecommendationCriteria.NONE).candidates())
                .extracting(ProblemRecommendation::title).containsExactly("Easy", "Hard");
        assertThat(service.recommend(7, new RecommendationCriteria(1900, 2100, null)).candidates())
                .extracting(ProblemRecommendation::title).containsExactly("Hard");
    }

    @Test
    void aTeamWithoutHistoryAndCodeforcesDownGetsNothingAndSaysWhy() {
        withoutHistory("assignments");
        expectedLevel("Avanzado");
        when(codeforces.problems()).thenThrow(new CodeforcesUnavailableException());

        var result = service.recommend(7, RecommendationCriteria.NONE);

        assertThat(result.problems()).isEmpty();
        assertThat(result.notices()).anyMatch(notice -> notice.contains("No se pudo consultar Codeforces"));
    }

    @Test
    void brokenDataIsNotMistakenForAMissingHistory() {
        withoutHistory("topics");

        assertThatThrownBy(() -> service.recommend(7, RecommendationCriteria.NONE))
                .isInstanceOf(TopicReportDataException.class);
        verifyNoInteractions(codeforces, teamSolved);
    }

    @Test
    void aTeamThatIsNotTheCoachsNeverFallsBackToCodeforces() {
        withoutHistory("assignments");
        when(groups.findMyTeams()).thenReturn(List.of());

        assertThatThrownBy(() -> service.recommend(7, RecommendationCriteria.NONE))
                .isInstanceOf(TopicReportDataException.class);
        verifyNoInteractions(codeforces, teamSolved, memberships);
    }

    private void withoutHistory(String field) {
        when(reports.getReport(7)).thenThrow(new TopicReportDataException("sin datos", Map.of(field, "falta")));
        expectedLevel("Intermedio");
    }

    private void expectedLevel(String level) {
        when(groups.findMyTeams()).thenReturn(List.of(new MyTeamResponse(7, "Equipo", null, level, null, null, null,
                null, null, 3L, 0L, null)));
    }

    private void activeMembers(int... users) {
        when(memberships.findMembersByTeamId(7)).thenReturn(java.util.Arrays.stream(users)
                .mapToObj(user -> new GroupMemberData(user, 7, user, "Usuario " + user, MembershipStatus.ACTIVO))
                .toList());
    }

    private void rating(int user, int rating) {
        var profile = new PractitionerProfile();
        profile.setCodeforcesRating(rating);
        when(profiles.requirePractitionerProfile(user)).thenReturn(profile);
    }

    @Test
    void codeforcesCompletesTheListWithProblemsThatAreNotInTheCatalog() {
        bank.put(1, List.of(local(11, "Local", "1100")));
        when(codeforces.problems()).thenReturn(List.of(
                cf(1, "A", "Registered", 1100, "graphs"), cf(2, "B", "New hard", 1300, "graphs"),
                cf(3, "C", "New easy", 1000, "Graphs"), cf(4, "D", "Other topic", 1100, "math"),
                cf(5, "E", "Out of range", 2500, "graphs"), cf(6, "F", "Extra", 1250, "graphs")));
        when(problems.findIdsBySourceCodes(eq(SourcePlatform.CODEFORCES), anyCollection()))
                .thenReturn(Map.of("1A", 99));

        var result = service.recommend(7, RecommendationCriteria.NONE);

        assertThat(result.problems()).extracting(ProblemRecommendation::title)
                .containsExactly("New easy", "Local", "Extra");
        ProblemRecommendation external = result.problems().getFirst();
        assertThat(external.source()).isEqualTo(Source.CODEFORCES);
        assertThat(external.problemId()).isNull();
        assertThat(external.url()).isEqualTo("https://codeforces.com/problemset/problem/3/C");
        assertThat(external.reason()).contains("impórtalo");
    }

    @Test
    void ifCodeforcesFailsTheLocalOptionsRemainAndTheLimitationIsReported() {
        bank.put(1, List.of(local(11, "Local", "1100")));
        when(codeforces.problems()).thenThrow(new CodeforcesUnavailableException());

        var result = service.recommend(7, RecommendationCriteria.NONE);

        assertThat(result.problems()).extracting(ProblemRecommendation::title).containsExactly("Local");
        assertThat(result.notices()).singleElement().asString().contains("Codeforces");
    }

    @Test
    void withoutSuitableOptionsNothingIsInvented() {
        var result = service.recommend(7, RecommendationCriteria.NONE);

        assertThat(result.problems()).isEmpty();
        assertThat(result.notices()).singleElement().asString().contains("graphs").contains("1000");
    }

    @Test
    void theCatalogIsReadPageByPage() {
        List<ProblemResponse> secondPage = new ArrayList<>(List.of(local(41, "Second page", "1000")));
        doAnswer(call -> {
            ProblemSearch search = call.getArgument(0);
            return search.page() == 0 ? new ProblemPageResponse(List.of(), 0, 100, 101, 2)
                    : new ProblemPageResponse(secondPage, 1, 100, 101, 2);
        }).when(problems).search(any());

        assertThat(service.recommend(7, RecommendationCriteria.NONE).problems())
                .extracting(ProblemRecommendation::title).containsExactly("Second page");
    }

    @Test
    void permissionIsCheckedByTheReportBeforeAnythingElseIsRead() {
        when(reports.getReport(7)).thenThrow(new ForbiddenException("No tiene autorización"));

        assertThatThrownBy(() -> service.recommend(7, RecommendationCriteria.NONE))
                .isInstanceOf(ForbiddenException.class);
        verifyNoInteractions(assignments, resolutions, problems, codeforces, teamSolved);
    }

    @Test
    void aSpanishTopicNameGetsCodeforcesBackupThroughItsTag() {
        weakTopics(topic(1, "Programación dinámica", 4, 1, true), topic(3, "Grafos", 4, 1, true));
        when(codeforces.problems()).thenReturn(List.of(
                cf(1, "A", "Knapsack", 1100, "dp"), cf(2, "B", "Paths", 1200, "graphs")));

        var result = service.recommend(7, RecommendationCriteria.NONE);

        assertThat(result.problems()).extracting(ProblemRecommendation::topic, ProblemRecommendation::title)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("Programación dinámica", "Knapsack"),
                        org.assertj.core.groups.Tuple.tuple("Grafos", "Paths"));
    }

    @Test
    void oneTopicOffersUpToFifteenCandidatesAndKeepsThreeAsDefaultPicks() {
        List<ProblemResponse> many = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            many.add(local(100 + i, "P" + (100 + i), String.valueOf(1000 + i)));
        }
        bank.put(1, many);

        var result = service.recommend(7, RecommendationCriteria.NONE);

        assertThat(result.candidates()).hasSize(15);
        assertThat(result.problems()).extracting(ProblemRecommendation::title).containsExactly("P100", "P106", "P113");
        assertThat(result.candidates()).containsAll(result.problems());
        verifyNoInteractions(codeforces);
    }

    @Test
    void candidatesCoverTheWholeRangeInsteadOfOnlyTheEasiestOnes() {
        List<ProblemResponse> many = new ArrayList<>();
        for (int i = 0; i <= 30; i++) {
            many.add(local(100 + i, "P" + (100 + i), String.valueOf(1000 + i * 10)));
        }
        bank.put(1, many);

        var result = service.recommend(7, RecommendationCriteria.NONE);

        assertThat(result.candidates()).hasSize(15);
        assertThat(result.candidates()).extracting(candidate -> Integer.parseInt(candidate.difficulty()))
                .anyMatch(difficulty -> difficulty >= 1270);
    }

    @Test
    void codeforcesCandidatesAreNotCutAtTheHundredEasiest() {
        List<CodeforcesProblem> many = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            many.add(cf(1000 + i, "A", "CF" + i, 1000 + i, "graphs"));
        }
        when(codeforces.problems()).thenReturn(many);

        var result = service.recommend(7, RecommendationCriteria.NONE);

        assertThat(result.candidates()).extracting(candidate -> Integer.parseInt(candidate.difficulty()))
                .anyMatch(difficulty -> difficulty >= 1250);
    }

    @Test
    void whatHalfTheTeamAlreadySolvedIsLeftOutAndTheRestSaysHowManySolvedIt() {
        bank.put(1, List.of(local(11, "Known", "1000"), local(12, "Partly", "1100"), local(13, "Fresh", "1200")));
        when(codeforces.problems()).thenReturn(List.of(cf(5, "B", "Known outside", 1100, "graphs")));
        when(teamSolved.solved(7)).thenReturn(new TeamSolvedService.TeamSolved(4, 4, false, false,
                Map.of("11A", 2, "12A", 1, "5B", 3)));

        var result = service.recommend(7, RecommendationCriteria.NONE);

        assertThat(result.candidates()).extracting(ProblemRecommendation::title).containsExactly("Partly", "Fresh");
        assertThat(result.candidates().getFirst().reason()).contains("Lo resolvieron 1 de 4 integrantes revisados");
        assertThat(result.candidates().get(1).reason()).doesNotContain("integrantes revisados");
        assertThat(result.notices()).anyMatch(notice -> notice.contains("la mitad o más"));
    }

    @Test
    void theTeamReviewNoticesReachTheResult() {
        bank.put(1, List.of(local(11, "Local", "1100")));
        when(teamSolved.solved(7)).thenReturn(new TeamSolvedService.TeamSolved(8, 5, false, false, Map.of()));

        assertThat(service.recommend(7, RecommendationCriteria.NONE).notices())
                .anyMatch(notice -> notice.contains("5 de 8"));
    }

    @Test
    void severalTopicsShareTheFifteenCandidates() {
        weakTopics(java.util.stream.IntStream.rangeClosed(1, 6)
                .mapToObj(id -> topic(id, "topic" + id, 4, 1, true)).toArray(TopicPerformance[]::new));
        for (int topicId = 1; topicId <= 6; topicId++) {
            List<ProblemResponse> many = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                int id = topicId * 100 + i;
                many.add(local(id, "P" + id, "1100"));
            }
            bank.put(topicId, many);
        }

        var result = service.recommend(7, RecommendationCriteria.NONE);

        assertThat(result.candidates()).hasSize(15).isEqualTo(result.problems());
    }

    private void weakTopics(TopicPerformance... topics) {
        when(reports.getReport(7)).thenReturn(
                new TeamTopicReportResponse(7, "m", "c", "e", 3, 0, List.of(topics)));
    }

    private static TopicPerformance topic(int id, String name, int assigned, int solved, boolean lowest) {
        return new TopicPerformance(id, name, assigned, solved, assigned - solved, 1, 0, BigDecimal.TEN, lowest);
    }

    private static TeamResolutionData resolution(int problemId, Verdict verdict) {
        return new TeamResolutionData(problemId, 1, 7, problemId, 1, 7, problemId, verdict);
    }

    private static ProblemSummary summary(int id, String rating) {
        return new ProblemSummary(id, "Solved " + id, "u", SourcePlatform.CODEFORCES, "x", rating, 1000, 256);
    }

    private static ProblemResponse local(int id, String title, String rating) {
        return new ProblemResponse(id, title, "https://example.test/" + id, SourcePlatform.CODEFORCES, id + "A",
                rating, 1000, 256, List.of());
    }

    private static CodeforcesProblem cf(int contest, String index, String name, int rating, String tag) {
        return new CodeforcesProblem(contest, index, name, rating, List.of(tag));
    }
}
