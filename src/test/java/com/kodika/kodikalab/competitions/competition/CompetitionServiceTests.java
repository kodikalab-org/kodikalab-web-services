package com.kodika.kodikalab.competitions.competition;

import com.kodika.kodikalab.common.exception.BadRequestException;
import com.kodika.kodikalab.common.exception.ConflictException;
import com.kodika.kodikalab.competitions.competitionaccess.CompetitionAccessService;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.common.exception.UnauthorizedException;
import com.kodika.kodikalab.competitions.competition.dto.ChangeCompetitionStatusRequest;
import com.kodika.kodikalab.competitions.competition.dto.CompetitionDetail;
import com.kodika.kodikalab.competitions.competition.dto.CompetitionListItem;
import com.kodika.kodikalab.competitions.competition.dto.CreateCompetitionRequest;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.teams.groupmembership.GroupMembershipService;
import com.kodika.kodikalab.teams.groupmembership.MembershipStatus;
import com.kodika.kodikalab.teams.groupmembership.dto.GroupMemberData;
import com.kodika.kodikalab.teams.studygroup.GroupStatus;
import com.kodika.kodikalab.teams.studygroup.StudyGroup;
import com.kodika.kodikalab.teams.studygroup.StudyGroupService;
import com.kodika.kodikalab.teams.studygroup.dto.StudyGroupSummary;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CompetitionServiceTests {
    static final OffsetDateTime START = OffsetDateTime.parse("2026-10-20T14:00:00-05:00");
    static final OffsetDateTime END = START.plusHours(5);

    CompetitionRepository repository;
    StudyGroupService groups;
    CurrentUserResolver resolver;
    PasswordEncoder encoder;
    EntityManager entityManager;
    GroupMembershipService memberships;
    CompetitionAccessService access;
    CompetitionService service;
    User coach;

    @BeforeEach
    void setUp() {
        repository = mock(CompetitionRepository.class);
        groups = mock(StudyGroupService.class);
        resolver = mock(CurrentUserResolver.class);
        encoder = mock(PasswordEncoder.class);
        entityManager = mock(EntityManager.class);
        memberships = mock(GroupMembershipService.class);
        access = mock(CompetitionAccessService.class);
        // Antes del inicio: aquí el estado solo cambia por las acciones del coach.
        service = serviceAt(START.minusDays(1));
        coach = user(10, Role.COACH, UserStatus.ACTIVO);
        when(resolver.currentUser()).thenReturn(coach);
        when(groups.findSummaryById(1)).thenReturn(Optional.of(new StudyGroupSummary(1, 10)));
        when(entityManager.find(StudyGroup.class, 1)).thenAnswer(invocation -> {
            StudyGroup group = new StudyGroup();
            group.setId(1);
            group.setStatus(GroupStatus.ACTIVO);
            return group;
        });
        when(entityManager.getReference(StudyGroup.class, 1)).thenAnswer(invocation -> {
            StudyGroup group = new StudyGroup();
            group.setId(1);
            return group;
        });
        when(encoder.encode(anyString())).thenReturn("$2a$hash");
        when(repository.save(any())).thenAnswer(invocation -> {
            Competition competition = invocation.getArgument(0);
            competition.setId(7);
            return competition;
        });
    }

    private CompetitionService serviceAt(OffsetDateTime now) {
        return new CompetitionServiceImpl(repository, groups, resolver, encoder, entityManager, memberships, access,
                Clock.fixed(now.toInstant(), ZoneOffset.UTC));
    }

    @Test
    void findsTheDetailWithoutExposingTheAccessKey() {
        StudyGroup group = new StudyGroup();
        group.setId(1);
        Competition competition = new Competition();
        competition.setId(7);
        competition.setGroup(group);
        competition.setEventName("Semanal 12");
        competition.setAccessKey("$2a$hash");
        competition.setPenaltyRule(PenaltyRule.IOI_POINTS);
        competition.setStatus(CompetitionStatus.EN_CURSO);
        competition.setStartsAt(START);
        competition.setEndsAt(END);
        when(repository.findById(7)).thenReturn(Optional.of(competition));
        when(repository.findById(8)).thenReturn(Optional.empty());

        assertThat(service.findDetailById(7)).contains(new CompetitionDetail(7, 1, "Semanal 12",
                CompetitionStatus.EN_CURSO, PenaltyRule.IOI_POINTS, START, END));
        assertThat(service.findDetailById(8)).isEmpty();
    }

    @Test
    void createsWithErdDefaultsAndDurationDerivedFromDates() {
        var response = service.create(request(1, "  Simulacro 1  ", "  ", null, null, null, null, null, START, END));

        assertThat(response.id()).isEqualTo(7);
        assertThat(response.teamId()).isEqualTo(1);
        assertThat(response.eventName()).isEqualTo("Simulacro 1");
        assertThat(response.description()).isNull();
        assertThat(response.accessType()).isEqualTo(CompetitionAccessType.PUBLICO_GRUPO);
        assertThat(response.penaltyRule()).isEqualTo(PenaltyRule.ICPC_20_MIN);
        assertThat(response.durationMinutes()).isEqualTo(300);
        assertThat(response.scoreboardFreezeMinutes()).isEqualTo(60);
        assertThat(response.status()).isEqualTo(CompetitionStatus.PROGRAMADA);
        assertThat(response.startsAt()).isEqualTo(START);
        assertThat(saved().getAccessKey()).isNull();
        verify(encoder, never()).encode(any());
    }

    @Test
    void acceptsExplicitValuesAndAlwaysStoresAScheduledCompetition() {
        var response = service.create(request(1, "ICPC Regional", "Evento oficial", CompetitionAccessType.PUBLICO_GRUPO,
                null, PenaltyRule.IOI_POINTS, 15, CompetitionStatus.PROGRAMADA, START, END));

        assertThat(response.penaltyRule()).isEqualTo(PenaltyRule.IOI_POINTS);
        assertThat(response.scoreboardFreezeMinutes()).isEqualTo(15);
        assertThat(response.status()).isEqualTo(CompetitionStatus.PROGRAMADA);
        assertThat(response.description()).isEqualTo("Evento oficial");
    }

    @ParameterizedTest
    @EnumSource(value = CompetitionStatus.class, names = {"EN_CURSO", "FINALIZADA"})
    void rejectsAnInitialStatusOtherThanScheduled(CompetitionStatus status) {
        assertThatThrownBy(() -> service.create(request(1, "ICPC Regional", null, null, null, null, null, status,
                START, END))).isInstanceOfSatisfying(CompetitionValidationException.class,
                exception -> assertThat(exception.getErrors()).containsKey("status"));
        verify(repository, never()).save(any());
    }

    @ParameterizedTest
    @EnumSource(value = GroupStatus.class, names = {"BORRADOR", "ARCHIVADO"})
    void requiresAnActiveGroup(GroupStatus groupStatus) {
        when(entityManager.find(StudyGroup.class, 1)).thenAnswer(invocation -> {
            StudyGroup group = new StudyGroup();
            group.setId(1);
            group.setStatus(groupStatus);
            return group;
        });

        assertThatThrownBy(() -> service.create(request(1, "Simulacro", null, null, null, null, null, null, START,
                END))).isInstanceOf(ConflictException.class).hasMessageContaining("grupo debe estar activo");
        verify(repository, never()).save(any());
    }

    @Test
    void defaultFreezeNeverExceedsAShortDuration() {
        var response = service.create(request(1, "Relámpago", null, null, null, null, null, null, START,
                START.plusMinutes(30)));

        assertThat(response.durationMinutes()).isEqualTo(30);
        assertThat(response.scoreboardFreezeMinutes()).isEqualTo(30);
    }

    @Test
    void privateCompetitionStoresOnlyAHashOfTheKey() {
        service.create(request(1, "Privada", null, CompetitionAccessType.PRIVADO_PASS, "secreto", null, null, null,
                START, END));

        verify(encoder).encode("secreto");
        assertThat(saved().getAccessKey()).isEqualTo("$2a$hash").isNotEqualTo("secreto");
        assertThat(saved().getAccessType()).isEqualTo(CompetitionAccessType.PRIVADO_PASS);
    }

    @Test
    void usesTheAuthenticatedCoachsTeamReferenceAndNeverTheCallersIdentity() {
        service.create(request(1, "Simulacro 1", null, null, null, null, null, null, START, END));

        assertThat(saved().getGroup().getId()).isEqualTo(1);
        verify(resolver).currentUser();
    }

    @Test
    void absentSessionIsUnauthorized() {
        when(resolver.currentUser()).thenThrow(new UnauthorizedException("Sin sesión"));

        assertThatThrownBy(() -> service.create(valid())).isInstanceOf(UnauthorizedException.class);
        verify(repository, never()).save(any());
    }

    @ParameterizedTest
    @MethodSource("deniedUsers")
    void onlyAnActiveCoachCanCreate(User user) {
        when(resolver.currentUser()).thenReturn(user);

        assertThatThrownBy(() -> service.create(valid())).isInstanceOf(ForbiddenException.class);
        verify(repository, never()).save(any());
    }

    static Stream<User> deniedUsers() {
        return Stream.of(user(11, Role.PRACTICANTE, UserStatus.ACTIVO), user(10, Role.COACH, UserStatus.SUSPENDIDO));
    }

    @Test
    void missingTeamIsNotFound() {
        when(groups.findSummaryById(2)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(request(2, "Simulacro", null, null, null, null, null, null, START, END)))
                .isInstanceOf(NotFoundException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void anotherCoachsTeamIsForbidden() {
        when(groups.findSummaryById(3)).thenReturn(Optional.of(new StudyGroupSummary(3, 99)));

        assertThatThrownBy(() -> service.create(request(3, "Simulacro", null, null, null, null, null, null, START, END)))
                .isInstanceOf(ForbiddenException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void incompleteTeamInformationIsAConflict() {
        when(groups.findSummaryById(4)).thenReturn(Optional.of(new StudyGroupSummary(4, null)));

        assertThatThrownBy(() -> service.create(request(4, "Simulacro", null, null, null, null, null, null, START, END)))
                .isInstanceOf(ConflictException.class);
    }

    @ParameterizedTest
    @MethodSource("invalidTeamIds")
    void teamIdIsRequiredAndPositive(Integer teamId) {
        assertThatThrownBy(() -> service.create(request(teamId, "Simulacro", null, null, null, null, null, null,
                START, END))).isInstanceOfSatisfying(CompetitionValidationException.class,
                exception -> assertThat(exception.getErrors()).containsKey("teamId"));
        verify(groups, never()).findSummaryById(any());
    }

    static Stream<Integer> invalidTeamIds() {
        return Stream.of(null, 0, -1);
    }

    @Test
    void missingBodyIsRejected() {
        assertThatThrownBy(() -> service.create(null)).isInstanceOfSatisfying(CompetitionValidationException.class,
                exception -> assertThat(exception.getErrors()).containsKey("body"));
    }

    @ParameterizedTest
    @MethodSource("invalidRequests")
    void invalidValuesAreRejectedWithTheFieldToCorrectAndNothingIsSaved(CreateCompetitionRequest request,
                                                                        String field) {
        assertThatThrownBy(() -> service.create(request)).isInstanceOfSatisfying(CompetitionValidationException.class,
                exception -> assertThat(exception.getErrors()).containsKey(field));
        verify(repository, never()).save(any());
    }

    static Stream<Arguments> invalidRequests() {
        String longKey = "ñ".repeat(37);
        return Stream.of(
                Arguments.of(request(1, null, null, null, null, null, null, null, START, END), "eventName"),
                Arguments.of(request(1, "   ", null, null, null, null, null, null, START, END), "eventName"),
                Arguments.of(request(1, "x".repeat(151), null, null, null, null, null, null, START, END), "eventName"),
                Arguments.of(request(1, "Simulacro", "x".repeat(501), null, null, null, null, null, START, END),
                        "description"),
                Arguments.of(request(1, "Simulacro", null, CompetitionAccessType.PRIVADO_PASS, null, null, null, null,
                        START, END), "accessKey"),
                Arguments.of(request(1, "Simulacro", null, CompetitionAccessType.PRIVADO_PASS, "   ", null, null, null,
                        START, END), "accessKey"),
                Arguments.of(request(1, "Simulacro", null, CompetitionAccessType.PRIVADO_PASS, longKey, null, null, null,
                        START, END), "accessKey"),
                Arguments.of(request(1, "Simulacro", null, CompetitionAccessType.PUBLICO_GRUPO, "secreto", null, null,
                        null, START, END), "accessKey"),
                Arguments.of(request(1, "Simulacro", null, null, "secreto", null, null, null, START, END), "accessKey"),
                Arguments.of(request(1, "Simulacro", null, null, null, null, null, null, null, END), "startsAt"),
                Arguments.of(request(1, "Simulacro", null, null, null, null, null, null, START, null), "endsAt"),
                Arguments.of(request(1, "Simulacro", null, null, null, null, null, null, START, START), "endsAt"),
                Arguments.of(request(1, "Simulacro", null, null, null, null, null, null, START, START.minusHours(1)),
                        "endsAt"),
                Arguments.of(request(1, "Simulacro", null, null, null, null, null, null, START,
                        START.plusSeconds(30)), "endsAt"),
                Arguments.of(request(1, "Simulacro", null, null, null, null, -1, null, START, END),
                        "scoreboardFreezeMinutes"),
                Arguments.of(request(1, "Simulacro", null, null, null, null, 301, null, START, END),
                        "scoreboardFreezeMinutes"));
    }

    @Test
    void reportsEveryInvalidFieldAtOnce() {
        var request = request(1, " ", "x".repeat(501), CompetitionAccessType.PRIVADO_PASS, null, null, null, null,
                START, START.minusHours(1));

        assertThatThrownBy(() -> service.create(request)).isInstanceOfSatisfying(CompetitionValidationException.class,
                exception -> assertThat(exception.getErrors()).containsOnlyKeys("eventName", "description", "accessKey",
                        "endsAt"));
    }

    @Test
    void boundaryValuesAreAccepted() {
        var response = service.create(request(1, "x".repeat(150), "y".repeat(500), null, null, null, 300, null, START,
                END));

        assertThat(response.eventName()).hasSize(150);
        assertThat(response.scoreboardFreezeMinutes()).isEqualTo(300);
    }

    @Test
    void duplicateNameAndStartInTheSameTeamIsAConflict() {
        when(repository.existsByGroupIdAndEventNameIgnoreCaseAndStartsAt(eq(1), eq("Simulacro 1"), eq(START)))
                .thenReturn(true);

        assertThatThrownBy(() -> service.create(request(1, " Simulacro 1 ", null, null, null, null, null, null, START,
                END))).isInstanceOf(ConflictException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void summaryExposesTheTeamAndStatusOfAnExistingCompetition() {
        Competition competition = new Competition();
        competition.setId(5);
        StudyGroup group = new StudyGroup();
        group.setId(1);
        competition.setGroup(group);
        competition.setStatus(CompetitionStatus.EN_CURSO);
        when(repository.findById(5)).thenReturn(Optional.of(competition));
        when(repository.findForUpdate(5)).thenReturn(Optional.of(competition));

        assertThat(service.findSummaryById(5)).hasValueSatisfying(summary -> {
            assertThat(summary.id()).isEqualTo(5);
            assertThat(summary.teamId()).isEqualTo(1);
            assertThat(summary.status()).isEqualTo(CompetitionStatus.EN_CURSO);
        });
        assertThat(service.findSummaryForUpdate(5)).isPresent();
        verify(repository).findForUpdate(5);
    }

    @Test
    void summaryOfAMissingCompetitionIsEmpty() {
        when(repository.findById(9)).thenReturn(Optional.empty());
        when(repository.findForUpdate(9)).thenReturn(Optional.empty());

        assertThat(service.findSummaryById(9)).isEmpty();
        assertThat(service.findSummaryForUpdate(9)).isEmpty();
    }

    // ---- cambio de estado: PROGRAMADA, EN_CURSO, FINALIZADA

    @Test
    void coachStartsAndThenFinishesTheCompetition() {
        Competition competition = competition(7, 1, CompetitionStatus.PROGRAMADA);
        when(repository.findForUpdate(7)).thenReturn(Optional.of(competition));

        var started = service.changeStatus(7, statusRequest(CompetitionStatus.EN_CURSO));
        assertThat(started.status()).isEqualTo(CompetitionStatus.EN_CURSO);
        assertThat(started.teamId()).isEqualTo(1);
        assertThat(competition.getStatus()).isEqualTo(CompetitionStatus.EN_CURSO);

        var finished = service.changeStatus(7, statusRequest(CompetitionStatus.FINALIZADA));
        assertThat(finished.status()).isEqualTo(CompetitionStatus.FINALIZADA);
        assertThat(competition.getStatus()).isEqualTo(CompetitionStatus.FINALIZADA);
        verify(repository, times(2)).findForUpdate(7);
        verify(repository, times(2)).save(competition);
    }

    @ParameterizedTest
    @MethodSource("transitionsThatAreNotOneStepForward")
    void statusCanOnlyAdvanceOneStepAtATime(CompetitionStatus current, CompetitionStatus target) {
        Competition competition = competition(7, 1, current);
        when(repository.findForUpdate(7)).thenReturn(Optional.of(competition));

        assertThatThrownBy(() -> service.changeStatus(7, statusRequest(target))).isInstanceOf(ConflictException.class)
                .hasMessageContaining(current.name()).hasMessageContaining(target.name());
        assertThat(competition.getStatus()).isEqualTo(current);
        verify(repository, never()).save(any());
    }

    @ParameterizedTest
    @MethodSource("statesTheScheduleAlreadyReached")
    void askingForAStateTheScheduleAlreadyReachedReturnsTheCompetition(CompetitionStatus stored,
            CompetitionStatus target, OffsetDateTime now) {
        Competition competition = competition(7, 1, stored);
        when(repository.findForUpdate(7)).thenReturn(Optional.of(competition));

        assertThat(serviceAt(now).changeStatus(7, statusRequest(target)).status()).isEqualTo(target);
        assertThat(competition.getStatus()).isEqualTo(target);
    }

    static Stream<Arguments> statesTheScheduleAlreadyReached() {
        return Stream.of(
                Arguments.of(CompetitionStatus.PROGRAMADA, CompetitionStatus.EN_CURSO, START),
                Arguments.of(CompetitionStatus.EN_CURSO, CompetitionStatus.EN_CURSO, START.plusMinutes(1)),
                Arguments.of(CompetitionStatus.EN_CURSO, CompetitionStatus.FINALIZADA, END),
                Arguments.of(CompetitionStatus.FINALIZADA, CompetitionStatus.FINALIZADA, END.plusDays(1)),
                // El coach finaliza antes de que se guarde el inicio que el horario ya produjo.
                Arguments.of(CompetitionStatus.PROGRAMADA, CompetitionStatus.FINALIZADA, START.plusMinutes(1)));
    }

    @Test
    void aCompetitionWhoseEndPassedCannotBeStartedEvenIfItIsStillStoredAsScheduled() {
        Competition competition = competition(7, 1, CompetitionStatus.PROGRAMADA);
        when(repository.findForUpdate(7)).thenReturn(Optional.of(competition));

        assertThatThrownBy(() -> serviceAt(END).changeStatus(7, statusRequest(CompetitionStatus.EN_CURSO)))
                .isInstanceOf(ConflictException.class).hasMessageContaining("de FINALIZADA a EN_CURSO");
        verify(repository, never()).save(any());
    }

    static Stream<Arguments> transitionsThatAreNotOneStepForward() {
        return Stream.of(
                Arguments.of(CompetitionStatus.PROGRAMADA, CompetitionStatus.PROGRAMADA),
                Arguments.of(CompetitionStatus.PROGRAMADA, CompetitionStatus.FINALIZADA),
                Arguments.of(CompetitionStatus.EN_CURSO, CompetitionStatus.PROGRAMADA),
                Arguments.of(CompetitionStatus.EN_CURSO, CompetitionStatus.EN_CURSO),
                Arguments.of(CompetitionStatus.FINALIZADA, CompetitionStatus.PROGRAMADA),
                Arguments.of(CompetitionStatus.FINALIZADA, CompetitionStatus.EN_CURSO),
                Arguments.of(CompetitionStatus.FINALIZADA, CompetitionStatus.FINALIZADA));
    }

    @ParameterizedTest
    @MethodSource("deniedUsers")
    void onlyAnActiveCoachCanChangeTheStatus(User user) {
        when(resolver.currentUser()).thenReturn(user);

        assertThatThrownBy(() -> service.changeStatus(7, statusRequest(CompetitionStatus.EN_CURSO)))
                .isInstanceOf(ForbiddenException.class);
        verify(repository, never()).findForUpdate(any());
        verify(repository, never()).save(any());
    }

    @Test
    void absentSessionCannotChangeTheStatus() {
        when(resolver.currentUser()).thenThrow(new UnauthorizedException("Sin sesión"));

        assertThatThrownBy(() -> service.changeStatus(7, statusRequest(CompetitionStatus.EN_CURSO)))
                .isInstanceOf(UnauthorizedException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void anotherCoachsCompetitionCannotBeStarted() {
        Competition competition = competition(7, 3, CompetitionStatus.PROGRAMADA);
        when(repository.findForUpdate(7)).thenReturn(Optional.of(competition));
        when(groups.findSummaryById(3)).thenReturn(Optional.of(new StudyGroupSummary(3, 99)));

        assertThatThrownBy(() -> service.changeStatus(7, statusRequest(CompetitionStatus.EN_CURSO)))
                .isInstanceOf(ForbiddenException.class);
        assertThat(competition.getStatus()).isEqualTo(CompetitionStatus.PROGRAMADA);
        verify(repository, never()).save(any());
    }

    @Test
    void missingCompetitionIsNotFoundWhenChangingTheStatus() {
        when(repository.findForUpdate(9)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.changeStatus(9, statusRequest(CompetitionStatus.EN_CURSO)))
                .isInstanceOf(NotFoundException.class);
        verify(repository, never()).save(any());
    }

    @ParameterizedTest
    @MethodSource("invalidTeamIds")
    void competitionIdMustBePositiveToChangeTheStatus(Integer id) {
        assertThatThrownBy(() -> service.changeStatus(id, statusRequest(CompetitionStatus.EN_CURSO)))
                .isInstanceOf(BadRequestException.class);
        verify(repository, never()).findForUpdate(any());
    }

    @Test
    void theNewStatusIsRequired() {
        for (ChangeCompetitionStatusRequest request : new ChangeCompetitionStatusRequest[]{null, statusRequest(null)}) {
            assertThatThrownBy(() -> service.changeStatus(7, request)).isInstanceOfSatisfying(
                    CompetitionValidationException.class,
                    exception -> assertThat(exception.getErrors()).containsKey("status"));
        }
        verify(repository, never()).findForUpdate(any());
    }

    @Test
    void incompleteTeamInformationBlocksTheStatusChange() {
        Competition withoutCoach = competition(7, 4, CompetitionStatus.PROGRAMADA);
        when(repository.findForUpdate(7)).thenReturn(Optional.of(withoutCoach));
        when(groups.findSummaryById(4)).thenReturn(Optional.of(new StudyGroupSummary(4, null)));
        assertThatThrownBy(() -> service.changeStatus(7, statusRequest(CompetitionStatus.EN_CURSO)))
                .isInstanceOf(ConflictException.class);

        Competition withoutTeam = competition(8, 1, CompetitionStatus.PROGRAMADA);
        withoutTeam.setGroup(null);
        when(repository.findForUpdate(8)).thenReturn(Optional.of(withoutTeam));
        assertThatThrownBy(() -> service.changeStatus(8, statusRequest(CompetitionStatus.EN_CURSO)))
                .isInstanceOf(ConflictException.class);
        verify(repository, never()).save(any());
    }

    // ---- competencias de un equipo

    @Test
    void responsibleCoachListsTheTeamsCompetitionsWithoutAskingForMemberships() {
        var items = List.of(item(8, CompetitionStatus.EN_CURSO, 2L), item(7, CompetitionStatus.PROGRAMADA, 0L));
        when(repository.findListItemsByTeamId(1)).thenReturn(items);

        var response = service.listByTeam(1);

        assertThat(response.teamId()).isEqualTo(1);
        assertThat(response.total()).isEqualTo(2);
        assertThat(response.items()).containsExactlyElementsOf(items);
        verifyNoInteractions(memberships);
    }

    @Test
    void activeMemberListsTheTeamsCompetitions() {
        when(resolver.currentUser()).thenReturn(user(11, Role.PRACTICANTE, UserStatus.ACTIVO));
        when(memberships.findMembersByTeamId(1)).thenReturn(List.of(
                new GroupMemberData(20, 1, 12, "Otro integrante", MembershipStatus.ACTIVO),
                new GroupMemberData(21, 1, 11, "Yo", MembershipStatus.ACTIVO)));
        when(repository.findListItemsByTeamId(1)).thenReturn(List.of(item(7, CompetitionStatus.PROGRAMADA, 1L)));

        assertThat(service.listByTeam(1).items()).hasSize(1);
    }

    @ParameterizedTest
    @EnumSource(value = MembershipStatus.class, names = {"RETIRADO", "EXPULSADO"})
    void formerMembersAndStrangersCannotListCompetitions(MembershipStatus status) {
        when(resolver.currentUser()).thenReturn(user(11, Role.PRACTICANTE, UserStatus.ACTIVO));
        when(memberships.findMembersByTeamId(1)).thenReturn(List.of(
                new GroupMemberData(20, 1, 11, "Ex integrante", status),
                new GroupMemberData(21, 1, 12, "Otro integrante", MembershipStatus.ACTIVO)));

        assertThatThrownBy(() -> service.listByTeam(1)).isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("No pertenece");
        verify(repository, never()).findListItemsByTeamId(any());
    }

    @Test
    void anotherCoachCannotListCompetitionsOfTheTeam() {
        when(resolver.currentUser()).thenReturn(user(77, Role.COACH, UserStatus.ACTIVO));

        assertThatThrownBy(() -> service.listByTeam(1)).isInstanceOf(ForbiddenException.class);
        verify(repository, never()).findListItemsByTeamId(any());
    }

    @Test
    void suspendedAccountCannotListCompetitions() {
        when(resolver.currentUser()).thenReturn(user(10, Role.COACH, UserStatus.SUSPENDIDO));

        assertThatThrownBy(() -> service.listByTeam(1)).isInstanceOf(ForbiddenException.class);
        verifyNoInteractions(groups);
    }

    @Test
    void listingAMissingTeamIsNotFound() {
        when(groups.findSummaryById(2)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.listByTeam(2)).isInstanceOf(NotFoundException.class);
    }

    @ParameterizedTest
    @MethodSource("invalidTeamIds")
    void listingRequiresAPositiveTeamId(Integer teamId) {
        assertThatThrownBy(() -> service.listByTeam(teamId)).isInstanceOfSatisfying(CompetitionValidationException.class,
                exception -> assertThat(exception.getErrors()).containsKey("teamId"));
        verify(groups, never()).findSummaryById(any());
    }

    @Test
    void aTeamWithoutCompetitionsGetsAnEmptyList() {
        when(repository.findListItemsByTeamId(1)).thenReturn(List.of());

        var response = service.listByTeam(1);

        assertThat(response.total()).isZero();
        assertThat(response.items()).isEmpty();
    }

    private static CompetitionListItem item(int id, CompetitionStatus status, long problems) {
        return new CompetitionListItem(id, "Competencia " + id, null, CompetitionAccessType.PUBLICO_GRUPO,
                PenaltyRule.ICPC_20_MIN, 300, 60, status, START, END, problems);
    }

    private static Competition competition(int id, int teamId, CompetitionStatus status) {
        StudyGroup group = new StudyGroup();
        group.setId(teamId);
        Competition competition = new Competition();
        competition.setId(id);
        competition.setGroup(group);
        competition.setEventName("Simulacro " + id);
        competition.setAccessType(CompetitionAccessType.PUBLICO_GRUPO);
        competition.setPenaltyRule(PenaltyRule.ICPC_20_MIN);
        competition.setDurationMinutes(300);
        competition.setScoreboardFreezeMinutes(60);
        competition.setStatus(status);
        competition.setStartsAt(START);
        competition.setEndsAt(END);
        return competition;
    }

    private static ChangeCompetitionStatusRequest statusRequest(CompetitionStatus status) {
        return new ChangeCompetitionStatusRequest(status);
    }

    private Competition saved() {
        ArgumentCaptor<Competition> captor = ArgumentCaptor.forClass(Competition.class);
        verify(repository).save(captor.capture());
        return captor.getValue();
    }

    private static CreateCompetitionRequest valid() {
        return request(1, "Simulacro 1", null, null, null, null, null, null, START, END);
    }

    private static CreateCompetitionRequest request(Integer teamId, String name, String description,
                                                    CompetitionAccessType accessType, String accessKey,
                                                    PenaltyRule penaltyRule, Integer freeze, CompetitionStatus status,
                                                    OffsetDateTime startsAt, OffsetDateTime endsAt) {
        return new CreateCompetitionRequest(teamId, name, description, accessType, accessKey, penaltyRule, freeze,
                status, startsAt, endsAt);
    }

    private static User user(int id, Role role, UserStatus status) {
        User user = new User();
        user.setId(id);
        user.setRole(role);
        user.setStatus(status);
        return user;
    }

    @Test
    void listFlagsPrivateContestsAndWhetherThePractitionerAlreadyHasAccess() {
        when(resolver.currentUser()).thenReturn(user(11, Role.PRACTICANTE, UserStatus.ACTIVO));
        when(memberships.findMembersByTeamId(1)).thenReturn(List.of(
                new com.kodika.kodikalab.teams.groupmembership.dto.GroupMemberData(5, 1, 11, "Ana",
                        MembershipStatus.ACTIVO)));
        CompetitionListItem open = item(7, CompetitionStatus.EN_CURSO, 0L);
        CompetitionListItem locked = privateItem(8);
        CompetitionListItem unlocked = privateItem(9);
        when(repository.findListItemsByTeamId(1)).thenReturn(List.of(open, locked, unlocked));
        when(access.grantedCompetitionIds(any())).thenReturn(java.util.Set.of(9));

        var items = service.listByTeam(1).items();

        assertThat(items).extracting(CompetitionListItem::requiresKey).containsExactly(false, true, true);
        assertThat(items).extracting(CompetitionListItem::hasAccess).containsExactly(true, false, true);
    }

    @Test
    void theOwningCoachAlwaysHasAccessToPrivateContests() {
        when(repository.findListItemsByTeamId(1)).thenReturn(List.of(privateItem(8)));

        var items = service.listByTeam(1).items();

        assertThat(items.get(0).requiresKey()).isTrue();
        assertThat(items.get(0).hasAccess()).isTrue();
    }

    private static CompetitionListItem privateItem(int id) {
        return new CompetitionListItem(id, "Privada " + id, null, CompetitionAccessType.PRIVADO_PASS,
                PenaltyRule.ICPC_20_MIN, 300, 60, CompetitionStatus.EN_CURSO, START, END, 0L);
    }
}
