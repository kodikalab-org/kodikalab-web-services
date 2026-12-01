package com.kodika.kodikalab.teams.studygroup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.teams.groupmembership.GroupMembership;
import com.kodika.kodikalab.teams.groupmembership.GroupMembershipRepository;
import com.kodika.kodikalab.teams.groupmembership.MembershipStatus;
import com.kodika.kodikalab.teams.groupmembership.dto.MembershipCount;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class TeamSearchServiceTests {
    private final CurrentUserResolver current = mock(CurrentUserResolver.class);
    private final StudyGroupService groups = mock(StudyGroupService.class);
    private final GroupMembershipRepository memberships = mock(GroupMembershipRepository.class);
    private final TeamSearchService service = new TeamSearchService(current, groups, memberships);
    private final User user = new User();

    @BeforeEach
    void practitioner() {
        user.setId(7); user.setRole(Role.PRACTICANTE); user.setStatus(UserStatus.ACTIVO);
        when(current.currentUser()).thenReturn(user);
    }

    @Test
    void ranksRealCompleteMatchesBeforeAlternativesAndBreaksTiesById() {
        when(groups.getAvailableGroups()).thenReturn(List.of(group(4, "viernes", "Div2"),
                group(3, "martes", "Div2"), group(2, "martes", "Div3"), group(1, "MARTES", "div3")));
        var result = service.search(criteria("martes", "Div3"));
        assertThat(result).extracting(m -> m.group().groupId()).containsExactly(1, 2, 3, 4);
        assertThat(result.getFirst().differences()).isEmpty();
        assertThat(result.get(2).differences()).singleElement().asString().contains("Nivel");
        assertThat(result.get(3).differences()).hasSize(2);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"?", "depende", "luego", "después de clases"})
    void incompleteOrAmbiguousAvailabilityNeverReadsGroups(String availability) {
        assertThatThrownBy(() -> service.search(criteria(availability, "Div3"))).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(groups, memberships);
    }

    @Test
    void missingLevelAndAmbiguousPreferencesNeverReadGroups() {
        for (var criteria : List.of(criteria("martes", null), criteria("martes", "?"),
                new TeamSearchCriteria("martes", "Div3", List.of("?")))) {
            assertThatThrownBy(() -> service.search(criteria)).isInstanceOf(IllegalArgumentException.class);
        }
        verifyNoInteractions(groups, memberships);
    }

    @Test
    void explicitUnrestrictedCriteriaPermitMissingStoredScheduleAndLevel() {
        when(groups.getAvailableGroups()).thenReturn(List.of(group(1, null, null)));
        assertThat(service.search(criteria("cualquier horario", "cualquier nivel")).getFirst().differences()).isEmpty();
    }

    @Test
    void incompleteStoredDataAndDifferentLevelsAreNotAssumedEquivalent() {
        when(groups.getAvailableGroups()).thenReturn(List.of(group(1, null, "Div3")));
        var match = service.search(criteria("martes", "principiante")).getFirst();
        assertThat(match.differences()).hasSize(2).anyMatch(s -> s.contains("no verificable"));
    }

    @Test
    void preferencesHaveTheSameWeightAsOtherCriteria() {
        var a = group(1, "martes", "Div3"); a.setDescription("Python");
        var b = group(2, "martes", "Div3"); b.setDescription("Java");
        when(groups.getAvailableGroups()).thenReturn(List.of(b, a));
        assertThat(service.search(new TeamSearchCriteria("martes", "Div3", List.of("Python"))))
                .extracting(m -> m.differences().size()).containsExactly(0, 1);
    }

    @Test
    void neverRelaxesEligibilityEvenWhenNoCompleteMatchExists() {
        var inactive = group(1, "martes", "Div3"); inactive.setStatus(GroupStatus.ARCHIVADO);
        var full = group(2, "martes", "Div3"); full.setMaxCapacity(1);
        var hidden = group(3, "martes", "Div3"); hidden.setVisibility(GroupVisibility.ARCHIVADO);
        var draft = group(4, "martes", "Div3"); draft.setStatus(GroupStatus.BORRADOR);
        var unknownCapacity = group(5, "martes", "Div3"); unknownCapacity.setMaxCapacity(null);
        when(groups.getAvailableGroups()).thenReturn(List.of(inactive, full, hidden, draft, unknownCapacity));
        when(memberships.countActiveAndPendingByGroupIds(any())).thenReturn(List.of(new MembershipCount(2, MembershipStatus.ACTIVO, 1L)));
        assertThat(service.search(criteria("cualquier horario", "cualquier nivel"))).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = MembershipStatus.class, names = {"ACTIVO", "PENDIENTE", "ACLARACION_SOLICITADA", "EXPULSADO"})
    void excludesMembershipsAndOpenApplications(MembershipStatus status) {
        var group = group(1, "martes", "Div3");
        var membership = new GroupMembership(); membership.setGroup(group); membership.setStatus(status);
        when(groups.getAvailableGroups()).thenReturn(List.of(group));
        when(memberships.findByPractitionerUserIdWithGroup(7)).thenReturn(List.of(membership));
        assertThat(service.search(criteria("martes", "Div3"))).isEmpty();
    }

    @Test
    void protectedGroupsCanBeDiscoveredButNoSecretIsReturned() {
        var group = group(1, "martes", "Div3"); group.setVisibility(GroupVisibility.PROTEGIDO);
        group.setInvitationCode("PRIVATE-CODE");
        when(groups.getAvailableGroups()).thenReturn(List.of(group));
        assertThat(service.search(criteria("martes", "Div3")).toString()).doesNotContain("PRIVATE-CODE", "invitationCode");
    }

    @Test
    void noEligibleGroupsIsAValidEmptyResult() {
        assertThat(service.search(criteria("martes", "Div3"))).isEmpty();
    }

    @Test
    void rejectsCoachAndInactiveAccountsBeforeReading() {
        user.setRole(Role.COACH);
        assertThatThrownBy(() -> service.search(criteria("martes", "Div3"))).isInstanceOf(ForbiddenException.class);
        user.setRole(Role.PRACTICANTE); user.setStatus(UserStatus.SUSPENDIDO);
        assertThatThrownBy(() -> service.search(criteria("martes", "Div3"))).isInstanceOf(ForbiddenException.class);
        verifyNoInteractions(groups, memberships);
    }

    private TeamSearchCriteria criteria(String availability, String level) {
        return new TeamSearchCriteria(availability, level, List.of());
    }

    private StudyGroup group(int id, String schedule, String level) {
        var group = new StudyGroup(); group.setId(id); group.setName("Grupo " + id);
        group.setSessionSchedule(schedule); group.setExpectedLevel(level); group.setMaxCapacity(10);
        group.setStatus(GroupStatus.ACTIVO); group.setVisibility(GroupVisibility.PUBLICO);
        return group;
    }
}
