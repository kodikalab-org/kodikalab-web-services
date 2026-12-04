package com.kodika.kodikalab.recommendations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.competitions.competition.CompetitionStatus;
import com.kodika.kodikalab.competitions.competitionproblem.CompetitionProblemService;
import com.kodika.kodikalab.competitions.competitionproblem.dto.TeamAssignedProblem;
import com.kodika.kodikalab.problems.codeforces.CodeforcesProblemCatalog;
import com.kodika.kodikalab.problems.problem.ProblemService;
import com.kodika.kodikalab.problems.problem.SourcePlatform;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.profiles.practitioner.PractitionerLevel;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfile;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfileService;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesClient;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesProblem;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesSubmission;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesUnavailableException;
import com.kodika.kodikalab.recommendations.MemberRecommendationService.Status;
import com.kodika.kodikalab.teams.groupmembership.GroupMembershipService;
import com.kodika.kodikalab.teams.groupmembership.MembershipStatus;
import com.kodika.kodikalab.teams.groupmembership.dto.GroupMemberData;
import com.kodika.kodikalab.teams.studygroup.StudyGroupService;
import com.kodika.kodikalab.teams.studygroup.dto.MyTeamResponse;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MemberRecommendationServiceTests {
    private final CurrentUserResolver currentUser = mock(CurrentUserResolver.class);
    private final StudyGroupService groups = mock(StudyGroupService.class);
    private final GroupMembershipService memberships = mock(GroupMembershipService.class);
    private final PractitionerProfileService profiles = mock(PractitionerProfileService.class);
    private final CodeforcesClient client = mock(CodeforcesClient.class);
    private final CompetitionProblemService assignments = mock(CompetitionProblemService.class);
    private final CodeforcesProblemCatalog catalog = mock(CodeforcesProblemCatalog.class);
    private final ProblemService problems = mock(ProblemService.class);
    private final User coach = mock(User.class);
    private final Map<Integer, List<GroupMemberData>> rosters = new HashMap<>();
    private final MemberRecommendationService service = new MemberRecommendationService(currentUser, groups,
            memberships, profiles, new TeamSolvedService(memberships, profiles, client), assignments,
            new CodeforcesSuggestions(catalog, problems, CandidateSampler.first()));

    @BeforeEach
    void aCoachWithTwoGroups() {
        when(coach.getRole()).thenReturn(Role.COACH);
        when(coach.getStatus()).thenReturn(UserStatus.ACTIVO);
        when(currentUser.currentUser()).thenReturn(coach);
        when(groups.findMyTeams()).thenReturn(List.of(team(7, "Alfa"), team(8, "Beta")));
        when(memberships.findMembersByTeamId(anyInt()))
                .thenAnswer(call -> rosters.getOrDefault(call.<Integer>getArgument(0), List.of()));
        when(profiles.requirePractitionerProfile(anyInt())).thenThrow(new NotFoundException("sin perfil"));
        when(problems.findIdsBySourceCodes(eq(SourcePlatform.CODEFORCES), anyCollection())).thenReturn(Map.of());
        when(assignments.findAssignedProblemsByTeamId(anyInt())).thenReturn(List.of());
        when(catalog.problems()).thenReturn(List.of(cf(1, "A", 800), cf(2, "A", 1200), cf(3, "A", 1300),
                cf(4, "A", 1500), cf(5, "A", 1900)));
    }

    @Test
    void aMemberIsServedAroundTheirRatingWithoutWhatTheySolved() {
        member(7, 21, "Sergio Pérez", MembershipStatus.ACTIVO);
        profile(21, "tourist_x", 1200, PractitionerLevel.AVANZADO);
        when(client.findHistory(eq("tourist_x"), anyInt())).thenReturn(List.of(accepted(3, "A")));
        when(assignments.findAssignedProblemsByTeamId(7)).thenReturn(List.of(
                new TeamAssignedProblem(1, 1, 7, 44, CompetitionStatus.PROGRAMADA)));
        when(problems.findIdsBySourceCodes(eq(SourcePlatform.CODEFORCES), anyCollection()))
                .thenReturn(Map.of("4A", 44));

        var outcome = service.recommend("sergio", null, null, RecommendationCriteria.NONE);

        assertThat(outcome.status()).isEqualTo(Status.FOUND);
        assertThat(outcome.result().minDifficulty()).isEqualTo(1200);
        assertThat(outcome.result().maxDifficulty()).isEqualTo(1500);
        assertThat(outcome.result().candidates()).extracting(ProblemRecommendation::difficulty)
                .containsExactly("1200");
        assertThat(outcome.result().candidates().getFirst().reason()).contains("impórtalo");
        assertThat(String.join(" ", outcome.result().notices()) + outcome.result().candidates())
                .doesNotContain("tourist_x").doesNotContain("Sergio");
    }

    @Test
    void aMemberWithoutHandleIsServedByLevelAndItIsSaid() {
        member(7, 21, "Sergio Pérez", MembershipStatus.ACTIVO);
        profile(21, null, 0, PractitionerLevel.INTERMEDIO);

        var result = service.recommend("Sergio Pérez", null, null, RecommendationCriteria.NONE).result();

        assertThat(result.minDifficulty()).isEqualTo(1200);
        assertThat(result.notices()).anyMatch(notice -> notice.contains("no tiene un usuario de Codeforces"));
        assertThat(result.notices()).anyMatch(notice -> notice.contains("nivel declarado (INTERMEDIO)"));
        verifyNoInteractions(client);
    }

    @Test
    void anUnreadableHistoryIsReportedAndATopicAndRangeAreHonoured() {
        member(7, 21, "Sergio Pérez", MembershipStatus.ACTIVO);
        profile(21, "tourist_x", 0, PractitionerLevel.PRINCIPIANTE);
        when(client.findHistory(anyString(), anyInt())).thenThrow(new CodeforcesUnavailableException());

        var result = service.recommend("Sergio", null, null, new RecommendationCriteria(1900, 2000, "grafos"))
                .result();

        assertThat(result.candidates()).extracting(ProblemRecommendation::difficulty).containsExactly("1900");
        assertThat(result.notices()).anyMatch(notice -> notice.contains("No pude consultar su historial"));
    }

    @Test
    void codeforcesDownMeansNoProposalsAndASaidReason() {
        member(7, 21, "Sergio Pérez", MembershipStatus.ACTIVO);
        when(catalog.problems()).thenThrow(new CodeforcesUnavailableException());

        var result = service.recommend("Sergio", null, null, RecommendationCriteria.NONE).result();

        assertThat(result.problems()).isEmpty();
        assertThat(result.notices()).anyMatch(notice -> notice.contains("No se pudo consultar Codeforces"));
    }

    @Test
    void onlyActiveMembersOfTheCoachsOwnGroupsAreFound() {
        member(7, 21, "Sergio Pérez", MembershipStatus.RETIRADO);
        member(9, 22, "Sergio Ajeno", MembershipStatus.ACTIVO);

        var gone = service.recommend("Sergio", null, null, RecommendationCriteria.NONE);
        var foreignTeam = service.recommend("Sergio", 9, 9, RecommendationCriteria.NONE);

        assertThat(gone.status()).isEqualTo(Status.NOT_FOUND);
        assertThat(foreignTeam.status()).isEqualTo(Status.NOT_FOUND);
        assertThat(gone.options()).isEmpty();
        verify(memberships, never()).findMembersByTeamId(9);
        verifyNoInteractions(profiles, client, catalog);
    }

    @Test
    void anythingButAnActiveCoachIsRejectedBeforeReading() {
        when(coach.getRole()).thenReturn(Role.PRACTICANTE);

        assertThatThrownBy(() -> service.recommend("Sergio", null, null, RecommendationCriteria.NONE))
                .isInstanceOf(ForbiddenException.class);
        verifyNoInteractions(groups, memberships, profiles, client, catalog);
    }

    @Test
    void anAmbiguousNameOffersDistinctLabelsAndALabelResolvesIt() {
        member(7, 21, "Sergio Pérez", MembershipStatus.ACTIVO);
        member(8, 25, "Sergio Pérez", MembershipStatus.ACTIVO);
        member(8, 23, "Sergio Díaz", MembershipStatus.ACTIVO);
        member(7, 23, "Sergio Díaz", MembershipStatus.ACTIVO);

        var ambiguous = service.recommend("sergio", null, null, RecommendationCriteria.NONE);

        assertThat(ambiguous.status()).isEqualTo(Status.AMBIGUOUS);
        assertThat(ambiguous.options()).extracting(MemberRecommendationService.Option::label)
                .containsExactly("Sergio Díaz", "Sergio Pérez (1)", "Sergio Pérez (2)");
        assertThat(ambiguous.options().getFirst().teams()).containsExactly("Alfa", "Beta");
        verifyNoInteractions(profiles, catalog);

        assertThat(service.recommend("Sergio Pérez (2)", null, null, RecommendationCriteria.NONE).status())
                .isEqualTo(Status.FOUND);
        verify(profiles, org.mockito.Mockito.atLeastOnce()).requirePractitionerProfile(25);
        verify(profiles, never()).requirePractitionerProfile(21);
    }

    @Test
    void theOpenTeamSettlesAnAmbiguousNameAndAPartialWordDoesNotMatch() {
        member(7, 21, "Sergio Pérez", MembershipStatus.ACTIVO);
        member(8, 25, "Sergio Díaz", MembershipStatus.ACTIVO);

        assertThat(service.recommend("Sergio", null, 8, RecommendationCriteria.NONE).status())
                .isEqualTo(Status.FOUND);
        verify(profiles, never()).requirePractitionerProfile(21);
        assertThat(service.recommend("er", null, null, RecommendationCriteria.NONE).status())
                .isEqualTo(Status.NOT_FOUND);
    }

    private void member(int team, int user, String name, MembershipStatus status) {
        rosters.computeIfAbsent(team, id -> new ArrayList<>())
                .add(new GroupMemberData(team * 100 + user, team, user, name, status));
    }

    private void profile(int user, String handle, int rating, PractitionerLevel level) {
        var profile = new PractitionerProfile();
        profile.setCodeforcesHandle(handle);
        profile.setCodeforcesRating(rating);
        profile.setCompetitiveLevel(level);
        org.mockito.Mockito.doReturn(profile).when(profiles).requirePractitionerProfile(user);
    }

    private static MyTeamResponse team(int id, String name) {
        return new MyTeamResponse(id, name, null, null, null, null, null, null, null, 1L, 0L, null);
    }

    private static CodeforcesProblem cf(int contest, String index, int rating) {
        return new CodeforcesProblem(contest, index, "P" + contest, rating, List.of("graphs"));
    }

    private static CodeforcesSubmission accepted(int contest, String index) {
        return new CodeforcesSubmission(1L, contest, index, null, "OK", null, null, null, null, null);
    }
}
