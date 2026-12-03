package com.kodika.kodikalab.agent.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.kodika.kodikalab.agent.app.actions.ActionDecisionRequest;
import com.kodika.kodikalab.agent.app.actions.ActionService;
import com.kodika.kodikalab.agent.app.context.PendingActionStore;
import com.kodika.kodikalab.agent.app.context.PendingActionStore.Create;
import com.kodika.kodikalab.agent.app.context.PendingActionStore.Join;
import com.kodika.kodikalab.agent.app.context.PendingActionStore.Official;
import com.kodika.kodikalab.agent.app.context.UserContextBuilder;
import com.kodika.kodikalab.agent.app.dto.AgentResponse;
import com.kodika.kodikalab.agent.app.dto.ChoicesInfo;
import com.kodika.kodikalab.agent.app.navigation.NavigationWorkflow;
import com.kodika.kodikalab.agent.app.tools.ActionsTools;
import com.kodika.kodikalab.agent.core.conversation.ChatRequest;
import com.kodika.kodikalab.agent.core.routing.RoutingWorkflow;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.competitions.competition.CompetitionService;
import com.kodika.kodikalab.competitions.competition.CompetitionStatus;
import com.kodika.kodikalab.competitions.competition.dto.CompetitionListItem;
import com.kodika.kodikalab.competitions.competition.dto.CompetitionListResponse;
import com.kodika.kodikalab.competitions.officialresult.OfficialResultService;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.profiles.coach.CoachProfileService;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfileService;
import com.kodika.kodikalab.teams.groupmembership.GroupMembership;
import com.kodika.kodikalab.teams.groupmembership.GroupMembershipService;
import com.kodika.kodikalab.teams.groupmembership.MembershipStatus;
import com.kodika.kodikalab.teams.studygroup.GroupStatus;
import com.kodika.kodikalab.teams.studygroup.GroupVisibility;
import com.kodika.kodikalab.teams.studygroup.StudyGroupService;
import com.kodika.kodikalab.teams.studygroup.TeamSearchService;
import com.kodika.kodikalab.teams.studygroup.dto.MyTeamResponse;
import com.kodika.kodikalab.teams.studygroup.dto.StudyGroupResponse;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import jakarta.validation.Validation;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** Selection options of the actions agent through the real chat flow; only the model and domain services are mocked. */
class AgentActionChoicesTests {
    private static final String CONVERSATION = "6d778b44-a0fc-4eb8-bcd1-b6f13f743217";
    private final ChatModel model = mock(ChatModel.class);
    private final CurrentUserResolver current = mock(CurrentUserResolver.class);
    private final User user = new User();
    private final PendingActionStore pending = new PendingActionStore();
    private final StudyGroupService groups = mock(StudyGroupService.class);
    private final TeamSearchService search = mock(TeamSearchService.class);
    private final GroupMembershipService memberships = mock(GroupMembershipService.class);
    private final CompetitionService competitions = mock(CompetitionService.class);
    private final OfficialResultService results = mock(OfficialResultService.class);
    private final PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
    private ActionService actions;
    private AgentService service;

    @BeforeEach @SuppressWarnings("unchecked") void setup() {
        user.setId(7); user.setRole(Role.PRACTICANTE); user.setStatus(UserStatus.ACTIVO);
        when(current.currentUser()).thenReturn(user);
        when(model.getOptions()).thenReturn(ToolCallingChatOptions.builder().build());
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        actions = new ActionService(current, pending, groups, search, memberships, mock(CoachProfileService.class),
                mock(PractitionerProfileService.class), competitions, results,
                Validation.buildDefaultValidatorFactory().getValidator(), tx);
        ObjectProvider<ChatModel> models = mock(ObjectProvider.class);
        ObjectProvider<ChatClient.Builder> clients = mock(ObjectProvider.class);
        when(models.getIfAvailable()).thenReturn(model);
        when(clients.getObject()).thenAnswer(call -> ChatClient.builder(model));
        var context = mock(UserContextBuilder.class);
        when(context.build(any(), any(), any())).thenReturn(Optional.empty());
        service = new AgentService(current, new RoutingWorkflow(), List.of(
                new AgentDefinition("actions", "Prepare platform actions", Set.of(Role.PRACTICANTE, Role.COACH), false,
                        List.of(new ActionsTools(actions))),
                new AgentDefinition("general", "Conversation", Set.of(Role.PRACTICANTE, Role.COACH), false, List.of())),
                models, clients, new AgentRateLimiter(Clock.systemUTC()), new NavigationWorkflow(), context);
        service.usePendingActions(pending);
    }

    private static StudyGroupResponse group(int id, String name, String level, GroupVisibility visibility) {
        return new StudyGroupResponse(id, name, null, level, 10, "Lunes 18:00", GroupStatus.ACTIVO, visibility, 3);
    }

    private void eligible(StudyGroupResponse... found) {
        when(search.search(any())).thenReturn(Arrays.stream(found)
                .map(g -> new TeamSearchService.Match(g, List.of())).toList());
    }

    private AgentResponse viaModel(String message, String tool, String arguments) {
        var call = new AssistantMessage.ToolCall("call1", "function", tool, arguments);
        when(model.call(any(Prompt.class))).thenReturn(
                new ChatResponse(List.of(new Generation(new AssistantMessage("{\"agent\":\"actions\"}")))),
                new ChatResponse(List.of(new Generation(AssistantMessage.builder().content("").toolCalls(List.of(call)).build()))));
        return service.chat(new ChatRequest(message, CONVERSATION, null));
    }

    private AgentResponse click(ChoicesInfo.Option option) {
        clearInvocations(model);
        var response = service.chat(new ChatRequest(option.message(), CONVERSATION, null));
        verify(model, never()).call(any(Prompt.class));
        return response;
    }

    private static void assertFriendly(AgentResponse response) {
        assertThat(response.message()).doesNotContain("[", "]", "(#", "Propuesta preparada", "tarjeta", "pide ");
        if (response.action() != null) {
            assertThat(response.action().summary()).doesNotContain("(#", "código de invitación", "PUBLICO",
                    "PROTEGIDO", "PENDIENTE", "CONFIRMADO");
        }
    }

    @Test void ambiguousJoinOffersOnlyTheCandidatesAndClickingOnePreparesExactlyThatGroup() {
        eligible(group(2, "Grupo Alfa", "Div3", GroupVisibility.PUBLICO),
                group(9, "GPC UPC SENIOR", "Avanzado", GroupVisibility.PUBLICO),
                group(12, "GPC UPC SENIOR", "Avanzado", GroupVisibility.PUBLICO));

        var asked = viaModel("Quiero unirme a GPC UPC Senior", "prepareJoinGroup", "{\"groupName\":\"GPC UPC Senior\"}");

        assertThat(asked.action()).isNull();
        assertFriendly(asked);
        var options = asked.choices().options();
        assertThat(options).hasSize(2).extracting(ChoicesInfo.Option::label).doesNotHaveDuplicates()
                .allMatch(label -> label.startsWith("GPC UPC SENIOR") && !label.contains("#"));
        assertThat(options).extracting(ChoicesInfo.Option::message).doesNotHaveDuplicates();
        assertThat(options.getFirst().detail()).contains("Avanzado", "Lunes 18:00", "Ingreso directo", "3/10");

        var ready = click(options.get(1));

        assertThat(ready.message()).isEqualTo("Revisa la propuesta y pulsa Confirmar o Cancelar.");
        assertThat(ready.choices()).isNull();
        assertThat(ready.action().status()).isEqualTo("PENDING");
        assertFriendly(ready);
        assertThat(pending.active(7, CONVERSATION).orElseThrow().operation()).isEqualTo(new Join(12));
        verify(memberships, never()).requestJoin(any(), any());

        var reminder = service.chat(new ChatRequest("sí", CONVERSATION, null));
        assertThat(reminder.message()).contains("botones");
        verify(memberships, never()).requestJoin(any(), any());

        var membership = new GroupMembership(); membership.setStatus(MembershipStatus.ACTIVO);
        when(memberships.requestJoin(12, null)).thenReturn(membership);
        var done = actions.confirm(new ActionDecisionRequest(CONVERSATION, ready.action().actionId()));
        assertThat(done.message()).doesNotContain("#", "ACTIVO", "membresía:");
        verify(memberships).requestJoin(12, null);
    }

    @Test void unknownNameOffersAtMostTenEligibleGroups() {
        var many = java.util.stream.IntStream.rangeClosed(1, 12)
                .mapToObj(i -> group(i, "Grupo " + i, null, GroupVisibility.PROTEGIDO)).toArray(StudyGroupResponse[]::new);
        eligible(many);

        var asked = viaModel("Quiero unirme a Nada", "prepareJoinGroup", "{\"groupName\":\"Nada\"}");

        assertThat(asked.choices().options()).hasSize(10);
        assertThat(asked.choices().options().getFirst().detail()).contains("Requiere aprobación");
        assertFriendly(asked);
        var ready = click(asked.choices().options().get(2));
        assertThat(pending.active(7, CONVERSATION).orElseThrow().operation()).isEqualTo(new Join(3));
        assertFriendly(ready);
    }

    @Test void createWithoutModeOffersDraftOrPublish() {
        user.setRole(Role.COACH);
        var asked = viaModel("Crea el grupo A", "prepareCreateGroup",
                "{\"name\":\"A\",\"expectedLevel\":\"Div3\",\"maxCapacity\":5}");

        assertThat(asked.choices().options()).hasSize(2);
        var ready = click(asked.choices().options().get(1));
        assertThat(((Create) pending.active(7, CONVERSATION).orElseThrow().operation()).request().draft()).isFalse();
        assertFriendly(ready);
        assertThat(actions.reject(new ActionDecisionRequest(CONVERSATION, ready.action().actionId())).message())
                .doesNotContain("ejecutó");
        verify(groups, never()).createGroup(any());
    }

    @Test void officialResultSelectsTeamCompetitionAndModeByClicking() {
        user.setRole(Role.COACH);
        when(groups.findMyTeams()).thenReturn(List.of(team(7, "Equipo"), team(8, "Equipo")));
        var date = OffsetDateTime.parse("2026-11-05T15:00:00-05:00");
        when(competitions.listByTeam(8)).thenReturn(new CompetitionListResponse(8, 2, List.of(
                competition(20, "Final", date), competition(21, "Clasificatorio", date))));
        when(results.get(anyInt())).thenThrow(new NotFoundException("sin resultado"));

        var teams = viaModel("Registra posición 2 con 3 problemas", "prepareOfficialResult",
                "{\"finalPosition\":2,\"solvedProblems\":3}");
        assertFriendly(teams);
        assertThat(teams.choices().options()).extracting(ChoicesInfo.Option::label).doesNotHaveDuplicates().hasSize(2);

        var list = click(teams.choices().options().get(1));
        assertFriendly(list);
        assertThat(list.choices().options()).extracting(ChoicesInfo.Option::label).containsExactly("Final", "Clasificatorio");
        assertThat(list.choices().options().getFirst().detail()).contains("Finalizada", "05/11/2026");

        var modes = click(list.choices().options().getFirst());
        assertFriendly(modes);
        assertThat(modes.choices().options()).hasSize(2);

        var ready = click(modes.choices().options().get(1));
        assertFriendly(ready);
        var operation = (Official) pending.active(7, CONVERSATION).orElseThrow().operation();
        assertThat(operation.competitionId()).isEqualTo(20);
        assertThat(operation.request().confirm()).isTrue();
        verify(results, never()).create(any(), any());
    }

    @Test void anOptionOnlyWorksInItsOwnConversation() {
        eligible(group(9, "A", null, GroupVisibility.PUBLICO), group(12, "A", null, GroupVisibility.PUBLICO));
        var asked = viaModel("Unirme a A", "prepareJoinGroup", "{\"groupName\":\"A\"}");
        assertThat(actions.selection("otra", asked.choices().options().getFirst().message())).isEmpty();
        user.setId(8);
        assertThat(actions.selection(CONVERSATION, asked.choices().options().getFirst().message())).isEmpty();
    }

    private static MyTeamResponse team(int id, String name) {
        return new MyTeamResponse(id, name, null, "Div3", 5, null, GroupStatus.ACTIVO, GroupVisibility.PUBLICO,
                null, 2L, 0L, null);
    }

    private static CompetitionListItem competition(int id, String name, OffsetDateTime date) {
        return new CompetitionListItem(id, name, null, null, null, null, null, CompetitionStatus.FINALIZADA,
                date, date.plusHours(5), 0L);
    }
}
