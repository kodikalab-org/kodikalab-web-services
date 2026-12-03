package com.kodika.kodikalab.competitions.competitionaccess;

import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.competitions.competition.Competition;
import com.kodika.kodikalab.competitions.competition.CompetitionAccessType;
import com.kodika.kodikalab.competitions.competition.CompetitionRepository;
import com.kodika.kodikalab.competitions.competition.CompetitionValidationException;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.teams.groupmembership.GroupMembershipService;
import com.kodika.kodikalab.teams.groupmembership.MembershipStatus;
import com.kodika.kodikalab.teams.groupmembership.dto.GroupMemberData;
import com.kodika.kodikalab.teams.studygroup.StudyGroup;
import com.kodika.kodikalab.teams.studygroup.StudyGroupService;
import com.kodika.kodikalab.teams.studygroup.dto.StudyGroupSummary;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CompetitionAccessServiceTests {
    CompetitionAccessRepository accesses;
    CompetitionRepository competitions;
    CurrentUserResolver resolver;
    StudyGroupService groups;
    GroupMembershipService memberships;
    PasswordEncoder encoder;
    EntityManager entityManager;
    CompetitionAccessService service;
    User practitioner;
    Competition competition;

    @BeforeEach
    void setUp() {
        accesses = mock(CompetitionAccessRepository.class);
        competitions = mock(CompetitionRepository.class);
        resolver = mock(CurrentUserResolver.class);
        groups = mock(StudyGroupService.class);
        memberships = mock(GroupMembershipService.class);
        encoder = mock(PasswordEncoder.class);
        entityManager = mock(EntityManager.class);
        service = new CompetitionAccessServiceImpl(accesses, competitions, resolver, groups, memberships, encoder,
                entityManager);

        practitioner = user(20, Role.PRACTICANTE);
        when(resolver.currentUser()).thenReturn(practitioner);
        StudyGroup group = new StudyGroup();
        group.setId(1);
        competition = new Competition();
        competition.setId(7);
        competition.setGroup(group);
        competition.setAccessType(CompetitionAccessType.PRIVADO_PASS);
        competition.setAccessKey("$2a$hash");
        when(competitions.findById(7)).thenReturn(Optional.of(competition));
        when(groups.findSummaryById(1)).thenReturn(Optional.of(new StudyGroupSummary(1, 10)));
        when(memberships.findMembersByTeamId(1)).thenReturn(List.of(
                new GroupMemberData(31, 1, 20, "Ana", MembershipStatus.ACTIVO),
                new GroupMemberData(33, 1, 22, "Retirada", MembershipStatus.RETIRADO)));
        when(encoder.matches("clave-correcta", "$2a$hash")).thenReturn(true);
        when(entityManager.getReference(any(), any())).thenAnswer(invocation -> {
            Class<?> type = invocation.getArgument(0);
            return type == User.class ? user(invocation.getArgument(1), Role.PRACTICANTE) : competition;
        });
    }

    @Test
    void theRightKeyStoresTheGrantOnce() {
        var response = service.grant(7, new AccessKeyRequest("clave-correcta"));

        assertThat(response.competitionId()).isEqualTo(7);
        assertThat(response.hasAccess()).isTrue();
        ArgumentCaptor<CompetitionAccess> saved = ArgumentCaptor.forClass(CompetitionAccess.class);
        verify(accesses).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getUser().getId()).isEqualTo(20);
        assertThat(saved.getValue().getCompetition()).isSameAs(competition);
        assertThat(saved.getValue().getGrantedAt()).isNotNull();
    }

    @Test
    void aWrongKeyIsRejectedWithTheStableCodeAndStoresNothing() {
        assertThatThrownBy(() -> service.grant(7, new AccessKeyRequest("otra")))
                .isInstanceOf(ContestKeyInvalidException.class).hasMessage("La clave de acceso es incorrecta");
        verify(accesses, never()).saveAndFlush(any());
    }

    @Test
    void aBlankKeyIsAValidationError() {
        assertThatThrownBy(() -> service.grant(7, new AccessKeyRequest("  ")))
                .isInstanceOfSatisfying(CompetitionValidationException.class,
                        exception -> assertThat(exception.getErrors()).containsKey("accessKey"));
        assertThatThrownBy(() -> service.grant(7, null)).isInstanceOf(CompetitionValidationException.class);
    }

    @Test
    void repeatingTheRightKeyIsIdempotent() {
        when(accesses.existsByCompetitionIdAndUserId(7, 20)).thenReturn(true);

        assertThat(service.grant(7, new AccessKeyRequest("lo-que-sea")).hasAccess()).isTrue();
        verify(accesses, never()).saveAndFlush(any());
    }

    @Test
    void aConcurrentDuplicateGrantStillSucceeds() {
        when(accesses.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("uq_competencia_acceso"));

        assertThat(service.grant(7, new AccessKeyRequest("clave-correcta")).hasAccess()).isTrue();
    }

    @Test
    void aPublicContestNeedsNoKey() {
        competition.setAccessType(CompetitionAccessType.PUBLICO_GRUPO);

        assertThat(service.grant(7, new AccessKeyRequest(null)).hasAccess()).isTrue();
        verify(accesses, never()).saveAndFlush(any());
    }

    @Test
    void onlyActiveMembersOfTheGroupCanSubmitTheKey() {
        when(resolver.currentUser()).thenReturn(user(22, Role.PRACTICANTE));
        assertThatThrownBy(() -> service.grant(7, new AccessKeyRequest("clave-correcta")))
                .isInstanceOf(ForbiddenException.class);
        when(resolver.currentUser()).thenReturn(user(99, Role.PRACTICANTE));
        assertThatThrownBy(() -> service.grant(7, new AccessKeyRequest("clave-correcta")))
                .isInstanceOf(ForbiddenException.class);
        verify(accesses, never()).saveAndFlush(any());
    }

    @Test
    void unknownContestIsNotFoundAndInactiveAccountsAreForbidden() {
        assertThatThrownBy(() -> service.grant(99, new AccessKeyRequest("x"))).isInstanceOf(NotFoundException.class);
        practitioner.setStatus(UserStatus.SUSPENDIDO);
        assertThatThrownBy(() -> service.grant(7, new AccessKeyRequest("x"))).isInstanceOf(ForbiddenException.class);
    }

    @Test
    void theOwningCoachNeedsNoKeyAndAnotherCoachIsForbidden() {
        when(resolver.currentUser()).thenReturn(user(10, Role.COACH));
        assertThat(service.grant(7, new AccessKeyRequest(null)).hasAccess()).isTrue();
        when(resolver.currentUser()).thenReturn(user(11, Role.COACH));
        assertThatThrownBy(() -> service.grant(7, new AccessKeyRequest(null))).isInstanceOf(ForbiddenException.class);
        verify(accesses, never()).saveAndFlush(any());
    }

    @Test
    void requireAccessLetsCoachesAndPublicContestsThroughAndBlocksUngrantedPractitioners() {
        assertThatCode(() -> service.requireAccess(competition, user(10, Role.COACH))).doesNotThrowAnyException();
        assertThatThrownBy(() -> service.requireAccess(competition, practitioner))
                .isInstanceOfSatisfying(ContestKeyRequiredException.class,
                        exception -> assertThat(ContestKeyRequiredException.CODE).isEqualTo("CONTEST_KEY_REQUIRED"));
        assertThatThrownBy(() -> service.requireAccess(7, practitioner))
                .isInstanceOf(ContestKeyRequiredException.class);

        when(accesses.existsByCompetitionIdAndUserId(7, 20)).thenReturn(true);
        assertThatCode(() -> service.requireAccess(competition, practitioner)).doesNotThrowAnyException();

        competition.setAccessType(CompetitionAccessType.PUBLICO_GRUPO);
        assertThatCode(() -> service.requireAccess(competition, user(21, Role.PRACTICANTE)))
                .doesNotThrowAnyException();
    }

    private static User user(int id, Role role) {
        User user = new User();
        user.setId(id);
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVO);
        return user;
    }
}
