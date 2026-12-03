package com.kodika.kodikalab.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.kodika.kodikalab.analytics.dto.TeamPerformanceSummary;
import com.kodika.kodikalab.analytics.dto.TeamPerformanceSummary.Status;
import com.kodika.kodikalab.analytics.dto.TeamRankingResponse;
import com.kodika.kodikalab.analytics.dto.TeamTopicReportResponse;
import com.kodika.kodikalab.analytics.dto.TeamTopicReportResponse.TopicPerformance;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.competitions.competition.CompetitionAccessType;
import com.kodika.kodikalab.competitions.competition.CompetitionService;
import com.kodika.kodikalab.competitions.competition.CompetitionStatus;
import com.kodika.kodikalab.competitions.competition.PenaltyRule;
import com.kodika.kodikalab.competitions.competition.dto.CompetitionListItem;
import com.kodika.kodikalab.competitions.competition.dto.CompetitionListResponse;
import com.kodika.kodikalab.competitions.competitionproblem.CompetitionProblemService;
import com.kodika.kodikalab.competitions.competitionproblem.dto.TeamAssignedProblem;
import com.kodika.kodikalab.competitions.officialresult.OfficialResultService;
import com.kodika.kodikalab.competitions.officialresult.OfficialResultStatus;
import com.kodika.kodikalab.competitions.officialresult.dto.OfficialResultResponse;
import com.kodika.kodikalab.competitions.problemresolution.ProblemResolutionService;
import com.kodika.kodikalab.competitions.problemresolution.Verdict;
import com.kodika.kodikalab.competitions.problemresolution.dto.TeamResolutionData;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.teams.groupmembership.GroupMembershipService;
import com.kodika.kodikalab.teams.groupmembership.MembershipStatus;
import com.kodika.kodikalab.teams.groupmembership.dto.GroupMemberData;
import com.kodika.kodikalab.teams.studygroup.StudyGroupService;
import com.kodika.kodikalab.teams.studygroup.dto.MyTeamResponse;
import com.kodika.kodikalab.teams.studygroup.dto.StudyGroupSummary;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TeamPerformanceSummaryServiceTests {
    static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-03T12:00:00Z");
    CurrentUserResolver currentUser = mock(CurrentUserResolver.class);
    StudyGroupService groups = mock(StudyGroupService.class);
    GroupMembershipService members = mock(GroupMembershipService.class);
    CompetitionProblemService assignments = mock(CompetitionProblemService.class);
    ProblemResolutionService resolutions = mock(ProblemResolutionService.class);
    CompetitionService competitions = mock(CompetitionService.class);
    OfficialResultService official = mock(OfficialResultService.class);
    TeamRankingService ranking = mock(TeamRankingService.class);
    TeamTopicReportService topics = mock(TeamTopicReportService.class);
    TeamPerformanceSummaryService service = new TeamPerformanceSummaryService(currentUser, groups, members,
            assignments, resolutions, competitions, official, ranking, topics,
            Clock.fixed(Instant.parse("2026-12-03T12:00:00Z"), ZoneOffset.UTC));
    User coach = new User();

    @BeforeEach
    void setUp() {
        coach.setId(20);
        coach.setRole(Role.COACH);
        coach.setStatus(UserStatus.ACTIVO);
        when(currentUser.currentUser()).thenReturn(coach);
        when(groups.findSummaryById(1)).thenReturn(Optional.of(new StudyGroupSummary(1, 20)));
        when(groups.findMyTeams()).thenReturn(List.of(new MyTeamResponse(1, "Algoritmos", null, null, null, null,
                null, null, null, null, null, null)));
        when(members.findMembersByTeamId(1)).thenReturn(List.of(
                new GroupMemberData(1, 1, 10, "Ana", MembershipStatus.ACTIVO),
                new GroupMemberData(2, 1, 11, "Beto", MembershipStatus.ACTIVO),
                new GroupMemberData(3, 1, 12, "Inactivo", MembershipStatus.RETIRADO)));
        when(official.history(1)).thenReturn(List.of());
        when(competitions.listByTeam(1)).thenReturn(new CompetitionListResponse(1, 0, List.of()));
        when(assignments.findAssignedProblemsByTeamId(1)).thenReturn(List.of());
        when(resolutions.findResolutionsByTeamId(1)).thenReturn(List.of());
        when(ranking.getRanking(1)).thenReturn(new TeamRankingResponse(1, TeamRankingResponse.Status.CALCULATED,
                "o", "t", List.of(new TeamRankingResponse.MemberStanding(1, 10, "Ana", 3, 1),
                new TeamRankingResponse.MemberStanding(2, 11, "Beto", 0, 2))));
    }

    static CompetitionListItem contest(int id, String name, CompetitionStatus status, String start, String end) {
        return new CompetitionListItem(id, name, null, CompetitionAccessType.PUBLICO_GRUPO, PenaltyRule.ICPC_20_MIN, 120,
                0, status, OffsetDateTime.parse(start), OffsetDateTime.parse(end), 3L);
    }

    void finishedContests(int count) {
        List<CompetitionListItem> items = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            items.add(contest(i, "Concurso " + i, CompetitionStatus.FINALIZADA, "2026-11-0" + i + "T10:00:00Z",
                    "2026-11-0" + i + "T12:00:00Z"));
        }
        when(competitions.listByTeam(1)).thenReturn(new CompetitionListResponse(1, count, items));
    }

    /** Problemas 100..100+n-1 asignados (uno por competencia 1) y resueltos los primeros {@code solved}. */
    void problems(int assigned, int solved, int competitionId) {
        List<TeamAssignedProblem> a = new ArrayList<>();
        List<TeamResolutionData> r = new ArrayList<>();
        for (int i = 0; i < assigned; i++) {
            a.add(new TeamAssignedProblem(i + 1, competitionId, 1, 100 + i, CompetitionStatus.FINALIZADA));
            r.add(new TeamResolutionData(i + 1, 1, 1, i + 1, competitionId, 1, 100 + i,
                    i < solved ? Verdict.ACCEPTED : Verdict.WRONG_ANSWER));
        }
        when(assignments.findAssignedProblemsByTeamId(1)).thenReturn(a);
        when(resolutions.findResolutionsByTeamId(1)).thenReturn(r);
    }

    static TopicPerformance topic(String name, int assigned, int solved, String coverage) {
        return new TopicPerformance(name.hashCode(), name, assigned, solved, assigned - solved, 1, 0,
                new BigDecimal(coverage), false);
    }

    void topicReport(int pending, TopicPerformance... t) {
        when(topics.getReport(1)).thenReturn(new TeamTopicReportResponse(1, "m", "c", "e", 2, pending, List.of(t)));
    }

    @Test
    void enoughDataGivesOkWithStrengthsAndWeaknessesBackedByEvidence() {
        finishedContests(2);
        problems(6, 4, 1);
        topicReport(0, topic("Grafos", 3, 3, "100.00"), topic("DP", 3, 1, "33.33"), topic("Mates", 3, 2, "66.67"));
        when(official.history(1)).thenReturn(List.of(new OfficialResultResponse(1, 2, 1, "Concurso 2", NOW, 3, 4,
                OfficialResultStatus.CONFIRMADO, NOW, NOW)));

        TeamPerformanceSummary summary = service.getSummary(1);

        assertThat(summary.status()).isEqualTo(Status.OK);
        assertThat(summary.teamName()).isEqualTo("Algoritmos");
        assertThat(summary.generatedAt()).isEqualTo(NOW);
        assertThat(summary.strengths()).extracting("topic").containsExactly("Grafos");
        assertThat(summary.strengths().getFirst().evidence()).contains("100%").contains("3 de 3")
                .doesNotContain("limitada");
        assertThat(summary.toReinforce()).extracting("topic").containsExactly("DP");
        assertThat(summary.metrics().activeMembers()).isEqualTo(2);
        assertThat(summary.metrics().assignedProblems()).isEqualTo(6);
        assertThat(summary.metrics().solvedProblems()).isEqualTo(4);
        assertThat(summary.metrics().completionRate()).isEqualByComparingTo("66.67");
        assertThat(summary.metrics().contestsFinished()).isEqualTo(2);
        assertThat(summary.metrics().lastContest().name()).isEqualTo("Concurso 2");
        assertThat(summary.metrics().lastContest().bestPosition()).isEqualTo(3);
        assertThat(summary.period().from()).isEqualTo(OffsetDateTime.parse("2026-11-01T10:00:00Z"));
        assertThat(summary.period().to()).isEqualTo(OffsetDateTime.parse("2026-11-02T12:00:00Z"));
        assertThat(summary.confirmed()).anyMatch(c -> c.startsWith("Grafos")).anyMatch(c -> c.startsWith("DP"))
                .anyMatch(c -> c.contains("posición 3")).anyMatch(c -> c.startsWith("1 de 2 integrantes"));
        assertThat(summary.needsEvidence()).isEmpty();
        assertThat(summary.unavailable()).isEmpty();
    }

    @Test
    void limitedActivitySeparatesConfirmedFromNeedsEvidenceAndWarnsTheScope() {
        finishedContests(1);
        problems(3, 1, 1);
        topicReport(0, topic("Grafos", 2, 2, "100.00"), topic("DP", 3, 0, "0.00"));

        TeamPerformanceSummary summary = service.getSummary(1);

        assertThat(summary.status()).isEqualTo(Status.LIMITED_ACTIVITY);
        assertThat(summary.confirmed()).anyMatch(c -> c.startsWith("DP")).noneMatch(c -> c.startsWith("Grafos"));
        assertThat(summary.needsEvidence()).anyMatch(c -> c.startsWith("Grafos") && c.contains("al menos 3"))
                .anyMatch(c -> c.contains("1 competencia(s) finalizada(s)") && c.contains("al menos 2"))
                .anyMatch(c -> c.contains("3 problema(s) asignado(s)") && c.contains("al menos 5"));
        assertThat(summary.strengths()).isEmpty();
        assertThat(summary.needsEvidence()).anyMatch(c -> c.startsWith("Grafos")
                && c.contains("posible fortaleza con poca evidencia"));
        assertThat(summary.toReinforce()).extracting("topic").containsExactly("DP");
        assertThat(summary.toReinforce().getFirst().evidence()).doesNotContain("limitada");
        assertThat(summary.unavailable()).containsExactly(
                "Resultado oficial confirmado de la última competencia («Concurso 1»)");
    }

    @Test
    void missingTopicReportKeepsAvailableDataAndListsWhatIsMissingWithoutInventingTopics() {
        finishedContests(2);
        problems(6, 3, 1);
        when(topics.getReport(1)).thenThrow(new TopicReportDataException("La información necesaria no está disponible",
                Map.of("topics", "Problemas sin clasificación por tema")));

        TeamPerformanceSummary summary = service.getSummary(1);

        assertThat(summary.status()).isEqualTo(Status.LIMITED_ACTIVITY);
        assertThat(summary.strengths()).isEmpty();
        assertThat(summary.toReinforce()).isEmpty();
        assertThat(summary.unavailable()).anyMatch(u -> u.startsWith("Reporte por tema"));
        assertThat(summary.confirmed()).anyMatch(c -> c.startsWith("El equipo resolvió 3 de 6"));
    }

    @Test
    void noFinishedContestMeansNoDataAndNoConclusions() {
        TeamPerformanceSummary summary = service.getSummary(1);

        assertThat(summary.status()).isEqualTo(Status.NO_DATA);
        assertThat(summary.strengths()).isEmpty();
        assertThat(summary.toReinforce()).isEmpty();
        assertThat(summary.confirmed()).isEmpty();
        assertThat(summary.needsEvidence()).isEmpty();
        assertThat(summary.unavailable()).containsExactly("Problemas asignados en competencias finalizadas");
        assertThat(summary.period()).isNull();
        assertThat(summary.metrics().completionRate()).isNull();
        assertThat(summary.metrics().lastContest()).isNull();
        verifyNoInteractions(topics);
    }

    @Test
    void assignedProblemsWithoutResolutionsAreNoData() {
        finishedContests(2);
        problems(4, 0, 1);
        when(resolutions.findResolutionsByTeamId(1)).thenReturn(List.of(
                new TeamResolutionData(1, 1, 1, 1, 1, 1, 100, Verdict.PENDIENTE)));

        TeamPerformanceSummary summary = service.getSummary(1);

        assertThat(summary.status()).isEqualTo(Status.NO_DATA);
        assertThat(summary.unavailable()).singleElement().asString().contains("1 pendientes");
        assertThat(summary.metrics().assignedProblems()).isEqualTo(4);
        assertThat(summary.strengths()).isEmpty();
    }

    @Test
    void resolutionsOfInactiveMembersAndUnfinishedContestsDoNotCount() {
        finishedContests(2);
        when(assignments.findAssignedProblemsByTeamId(1)).thenReturn(List.of(
                new TeamAssignedProblem(1, 1, 1, 100, CompetitionStatus.FINALIZADA),
                new TeamAssignedProblem(2, 2, 1, 101, CompetitionStatus.EN_CURSO)));
        when(resolutions.findResolutionsByTeamId(1)).thenReturn(List.of(
                new TeamResolutionData(1, 3, 1, 1, 1, 1, 100, Verdict.ACCEPTED),
                new TeamResolutionData(2, 1, 1, 2, 2, 1, 101, Verdict.ACCEPTED)));

        assertThat(service.getSummary(1).status()).isEqualTo(Status.NO_DATA);
    }

    @Test
    void aCoachWhoDoesNotOwnTheTeamIsForbiddenBeforeReadingAnyData() {
        when(groups.findSummaryById(1)).thenReturn(Optional.of(new StudyGroupSummary(1, 99)));

        assertThatThrownBy(() -> service.getSummary(1)).isInstanceOf(ForbiddenException.class);
        verifyNoInteractions(assignments, resolutions, competitions, official, ranking, topics);
    }

    @Test
    void aPractitionerIsForbidden() {
        coach.setRole(Role.PRACTICANTE);

        assertThatThrownBy(() -> service.getSummary(1)).isInstanceOf(ForbiddenException.class);
        verifyNoInteractions(groups, assignments, topics);
    }

    @Test
    void anUnknownTeamIsNotFound() {
        when(groups.findSummaryById(5)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getSummary(5)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void onlyReadsAndNeverWrites() {
        finishedContests(2);
        problems(6, 4, 1);
        topicReport(0, topic("Grafos", 3, 3, "100.00"));

        service.getSummary(1);

        verify(topics).getReport(1);
        verify(ranking).getRanking(1);
        org.mockito.Mockito.verify(official, org.mockito.Mockito.never()).create(any(), any());
        org.mockito.Mockito.verify(official, org.mockito.Mockito.never()).update(any(), any());
    }
}
