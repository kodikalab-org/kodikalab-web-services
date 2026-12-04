package com.kodika.kodikalab.agent.app.actions;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.any;
import com.kodika.kodikalab.agent.app.context.PendingActionStore;
import com.kodika.kodikalab.agent.app.context.PendingActionStore.*;
import com.kodika.kodikalab.common.exception.*;
import com.kodika.kodikalab.competitions.competition.*;
import com.kodika.kodikalab.competitions.competition.dto.*;
import com.kodika.kodikalab.competitions.officialresult.*;
import com.kodika.kodikalab.competitions.officialresult.dto.*;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.profiles.coach.CoachProfileService;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfileService;
import com.kodika.kodikalab.teams.groupmembership.*;
import com.kodika.kodikalab.teams.studygroup.*;
import com.kodika.kodikalab.teams.studygroup.dto.*;
import com.kodika.kodikalab.users.*;
import jakarta.validation.Validation;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class ActionServiceTests {
    final CurrentUserResolver current = mock(CurrentUserResolver.class);
    final PendingActionStore store = new PendingActionStore();
    final StudyGroupService groups = mock(StudyGroupService.class);
    final TeamSearchService search = mock(TeamSearchService.class);
    final GroupMembershipService memberships = mock(GroupMembershipService.class);
    final CoachProfileService coaches = mock(CoachProfileService.class);
    final PractitionerProfileService practitioners = mock(PractitionerProfileService.class);
    final CompetitionService competitions = mock(CompetitionService.class);
    final OfficialResultService results = mock(OfficialResultService.class);
    final PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
    final User user = new User();
    ActionService service;
    final String conversation = UUID.randomUUID().toString();

    @BeforeEach void setup() {
        user.setId(1); user.setRole(Role.COACH); user.setStatus(UserStatus.ACTIVO);
        when(current.currentUser()).thenReturn(user);
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new ActionService(current,store,groups,search,memberships,coaches,practitioners,competitions,results,
                Validation.buildDefaultValidatorFactory().getValidator(),tx);
    }
    Entry create() { return service.prepare(conversation,Type.CREATE_GROUP,Map.of("name","A","draft",true)); }
    ActionDecisionRequest decision(Entry e) { return new ActionDecisionRequest(conversation,e.id()); }

    @Test void preparationDoesNotWriteAndConfirmationCommitsExactlyOnce() {
        Entry entry = create();
        verify(groups,never()).createGroup(any()); verifyNoInteractions(tx);
        var saved = new StudyGroup(); saved.setId(5);saved.setName("A");saved.setStatus(GroupStatus.BORRADOR);
        when(groups.createGroup(any())).thenReturn(saved);
        var result = service.confirm(decision(entry));
        assertThat(result.action().status()).isEqualTo("EXECUTED");
        assertThat(service.confirm(decision(entry))).isSameAs(result);
        verify(groups,times(1)).createGroup(any());verify(tx).commit(any());
    }

    @Test void missingModeAndInvalidDtoNeverWrite() {
        assertThatThrownBy(() -> service.prepare(conversation,Type.CREATE_GROUP,Map.of("name","A"))).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.prepare(conversation,Type.CREATE_GROUP,Map.of("draft",true,"maxCapacity",-1))).isInstanceOf(FieldValidationException.class);
        verify(groups,never()).createGroup(any());
    }

    @Test void aGroupWithoutDataAsksForEverythingMissingInOneMessage() {
        assertThatThrownBy(() -> service.prepare(conversation,Type.CREATE_GROUP,Map.of()))
            .isInstanceOfSatisfying(SelectionRequiredException.class, asked -> assertThat(asked.choices().options()).hasSize(2))
            .hasMessage("Para preparar el grupo, indícame en un solo mensaje: el nombre; si lo guardo como borrador o lo publico; el nivel esperado (solo si lo publico); el cupo (solo si lo publico).");
        verify(groups,never()).createGroup(any());
    }

    @Test void suppliedGroupDataIsNeverAskedAgain() {
        assertThatThrownBy(() -> service.prepare(conversation,Type.CREATE_GROUP,Map.of("maxCapacity",10)))
            .hasMessage("Para preparar el grupo, indícame en un solo mensaje: el nombre; si lo guardo como borrador o lo publico; el nivel esperado (solo si lo publico).");
        assertThatThrownBy(() -> service.prepare(conversation,Type.CREATE_GROUP,Map.of("name","A")))
            .hasMessage("Para preparar el grupo, indícame en un solo mensaje: si lo guardo como borrador o lo publico; el nivel esperado (solo si lo publico).");
        assertThatThrownBy(() -> service.prepare(conversation,Type.CREATE_GROUP,Map.of("expectedLevel","Div3")))
            .hasMessage("¿Quieres guardar el grupo como borrador o publicarlo?");
        Entry ready = service.prepare(conversation,Type.CREATE_GROUP,Map.of("draft",false));
        assertThat(ready.state()).isEqualTo(State.PENDING);
        verify(groups,never()).createGroup(any()); verifyNoInteractions(tx);
    }

    @Test void publishingAsksForLevelAndCapacityTogether() {
        assertThatThrownBy(() -> service.prepare(conversation,Type.CREATE_GROUP,Map.of("name","A","draft",false)))
            .isInstanceOf(BadRequestException.class)
            .hasMessage("Para preparar el grupo, indícame en un solo mensaje: el nivel esperado; el cupo.");
    }

    @Test void aSingleMissingGroupValueKeepsItsOwnQuestion() {
        assertThatThrownBy(() -> service.prepare(conversation,Type.CREATE_GROUP,Map.of("draft",true)))
            .hasMessage("¿Qué nombre tendrá el grupo?");
        assertThatThrownBy(() -> service.prepare(conversation,Type.CREATE_GROUP,Map.of("name","A","draft",false,"maxCapacity",5,"newAction",true)))
            .hasMessage("Indica el nivel esperado para publicar el grupo.");
        assertThatThrownBy(() -> service.prepare(conversation,Type.CREATE_GROUP,Map.of("name","A","draft",false,"expectedLevel","Div3","newAction",true)))
            .hasMessage("Indica el cupo para publicar el grupo.");
    }

    @Test void continuationsRetainDraftAndCorrectionsReplaceConfirmation() {
        assertThatThrownBy(() -> service.prepare(conversation,Type.CREATE_GROUP,Map.of("name","A"))).isInstanceOf(BadRequestException.class);
        Entry old = service.prepare(conversation,Type.CREATE_GROUP,Map.of("draft",true));
        Entry next = service.prepare(conversation,Type.CREATE_GROUP,Map.of("name","B"));
        assertThat(((Create)next.operation()).request().name()).isEqualTo("B");
        assertThatThrownBy(() -> service.confirm(decision(old))).isInstanceOf(ConflictException.class);
    }

    @Test void cancellationDoesNotStartATransaction() {
        Entry entry = create();
        assertThat(service.reject(decision(entry)).action().status()).isEqualTo("CANCELLED");
        assertThatThrownBy(() -> service.confirm(decision(entry))).isInstanceOf(ConflictException.class);
        verifyNoInteractions(tx);
    }

    @Test void changedRoleAndInactiveAccountCannotExecute() {
        Entry entry = create(); user.setRole(Role.PRACTICANTE);
        assertThatThrownBy(() -> service.confirm(decision(entry))).isInstanceOf(ForbiddenException.class);
        verify(groups,never()).createGroup(any());
        user.setStatus(UserStatus.SUSPENDIDO);
        assertThatThrownBy(() -> service.prepare(conversation,Type.JOIN_GROUP,Map.of())).isInstanceOf(ForbiddenException.class);
    }

    @Test void unexpectedCommitFailureIsNotReportedAsRollbackAndCannotRepeat() {
        Entry entry = create(); when(groups.createGroup(any())).thenReturn(new StudyGroup());
        doThrow(new org.springframework.transaction.TransactionSystemException("commit uncertain")).when(tx).commit(any());
        assertThatThrownBy(() -> service.confirm(decision(entry))).isInstanceOf(ServiceUnavailableException.class).hasMessageContaining("determinar");
        assertThatThrownBy(() -> service.confirm(decision(entry))).isInstanceOf(ConflictException.class);
        verify(groups,times(1)).createGroup(any());
    }

    @Test void businessFailureRollsBackAndCannotRepeatAutomatically() {
        Entry entry = create(); when(groups.createGroup(any())).thenThrow(new ConflictException("No disponible"));
        assertThatThrownBy(() -> service.confirm(decision(entry))).isInstanceOf(ConflictException.class);
        verify(tx).rollback(any());
        assertThatThrownBy(() -> service.confirm(decision(entry))).isInstanceOf(ConflictException.class);
        verify(groups,times(1)).createGroup(any());
    }

    @Test void joinResolvesOnlyEligibleNamedGroupsAndRechecksBeforeWriting() {
        user.setRole(Role.PRACTICANTE);
        var group = new StudyGroupResponse(7,"Equipo A",null,null,5,null,GroupStatus.ACTIVO,GroupVisibility.PROTEGIDO,2);
        when(search.search(any())).thenReturn(List.of(new TeamSearchService.Match(group,List.of())));
        Entry entry = service.prepare(conversation,Type.JOIN_GROUP,Map.of("groupName","Equipo A"));
        assertThat(entry.summary()).contains("debe aprobar");verify(memberships,never()).requestJoin(any(),any());
        var membership = new GroupMembership(); membership.setStatus(MembershipStatus.PENDIENTE);
        when(memberships.requestJoin(7,null)).thenReturn(membership);
        assertThat(service.confirm(decision(entry)).message()).contains("solicitud");
        verify(memberships).requestJoin(7,null);
    }

    @Test void duplicateNamesRequireAnExplicitVerifiableLabel() {
        user.setRole(Role.PRACTICANTE);
        var one = new StudyGroupResponse(7,"A",null,null,5,null,GroupStatus.ACTIVO,GroupVisibility.PUBLICO,2);
        var two = new StudyGroupResponse(8,"A",null,null,5,null,GroupStatus.ACTIVO,GroupVisibility.PUBLICO,2);
        when(search.search(any())).thenReturn(List.of(new TeamSearchService.Match(one,List.of()),new TeamSearchService.Match(two,List.of())));
        assertThatThrownBy(() -> service.prepare(conversation,Type.JOIN_GROUP,Map.of("groupName","A")))
            .isInstanceOfSatisfying(SelectionRequiredException.class, e -> assertThat(e.choices().options())
                .extracting(o -> o.label()).containsExactly("A (1)", "A (2)"));
        Entry chosen = service.prepare(conversation,Type.JOIN_GROUP,Map.of("groupName","A (#8)"));
        assertThat(chosen.operation()).isEqualTo(new Join(8));
        verify(memberships,never()).requestJoin(any(),any());
    }

    @Test void explicitlyNewActionDoesNotInheritThePreviousCreationMode() {
        create();
        assertThatThrownBy(() -> service.prepare(conversation,Type.CREATE_GROUP,Map.of("name","Otra","newAction",true)))
            .isInstanceOf(BadRequestException.class).hasMessageContaining("borrador");
        assertThat(store.active(1,conversation).orElseThrow().fields()).doesNotContainKey("draft");
    }

    @Test void changedJoinEligibilityPreventsTheWrite() {
        user.setRole(Role.PRACTICANTE);
        var group = new StudyGroupResponse(7,"A",null,null,5,null,GroupStatus.ACTIVO,GroupVisibility.PUBLICO,2);
        when(search.search(any())).thenReturn(List.of(new TeamSearchService.Match(group,List.of())),List.of());
        Entry entry = service.prepare(conversation,Type.JOIN_GROUP,Map.of("groupName","A"));
        assertThatThrownBy(() -> service.confirm(decision(entry))).isInstanceOf(BadRequestException.class);
        verify(memberships,never()).requestJoin(any(),any());
    }

    @Test void officialResultsUseTheAuthorizedTeamAndExplicitPublicationMode() {
        when(groups.findMyTeams()).thenReturn(List.of(new MyTeamResponse(7,"Equipo",null,null,5,null,GroupStatus.ACTIVO,GroupVisibility.PUBLICO,null,0L,0L,null)));
        var competition = new CompetitionListItem(9,"Final",null,null,null,null,null,CompetitionStatus.FINALIZADA,null,null,0L);
        when(competitions.listByTeam(7)).thenReturn(new CompetitionListResponse(7,1,List.of(competition)));
        when(results.get(9)).thenThrow(new NotFoundException("sin resultado"));
        Entry entry = service.prepare(conversation,Type.OFFICIAL_RESULT,Map.of("teamName","Equipo","competitionName","Final","finalPosition",2,"solvedProblems",0,"confirm",true));
        verify(results,never()).create(any(),any());
        when(results.create(any(),any())).thenReturn(new OfficialResultResponse(1,9,7,"Final",null,2,0,OfficialResultStatus.CONFIRMADO,null,null));
        assertThat(service.confirm(decision(entry)).message()).contains("confirmado oficialmente");
        verify(results).create(9,new OfficialResultRequest(2,0,true));
    }
}
