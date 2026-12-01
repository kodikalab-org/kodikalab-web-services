package com.kodika.kodikalab.agent.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.kodika.kodikalab.agent.app.context.TeamSearchContext;
import com.kodika.kodikalab.agent.app.context.UserContextBuilder;
import com.kodika.kodikalab.agent.app.navigation.NavigationWorkflow;
import com.kodika.kodikalab.agent.app.tools.TeamsTools;
import com.kodika.kodikalab.agent.core.conversation.ChatRequest;
import com.kodika.kodikalab.agent.core.routing.RoutingWorkflow;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.teams.studygroup.TeamSearchService;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.beans.factory.ObjectProvider;

class AgentActionRoutingTests {
    private static final String CONVERSATION = "6d778b44-a0fc-4eb8-bcd1-b6f13f743217";
    private final com.kodika.kodikalab.agent.app.actions.ActionService actions = mock(com.kodika.kodikalab.agent.app.actions.ActionService.class);
    private final ChatModel model = mock(ChatModel.class);
    private final CurrentUserResolver current = mock(CurrentUserResolver.class);
    private final User user = new User();
    private final com.kodika.kodikalab.agent.app.context.PendingActionStore pending = new com.kodika.kodikalab.agent.app.context.PendingActionStore();
    private final TeamSearchContext searches = new TeamSearchContext();
    private AgentService service;

    @BeforeEach @SuppressWarnings("unchecked") void setup() {
        user.setId(7); user.setRole(Role.PRACTICANTE); user.setStatus(UserStatus.ACTIVO);
        when(current.currentUser()).thenReturn(user);
        when(model.getOptions()).thenReturn(ToolCallingChatOptions.builder().build());
        ObjectProvider<ChatModel> models = mock(ObjectProvider.class);
        ObjectProvider<ChatClient.Builder> clients = mock(ObjectProvider.class);
        when(models.getIfAvailable()).thenReturn(model);
        when(clients.getObject()).thenAnswer(call -> ChatClient.builder(model));
        var tools = new TeamsTools(current, searches, mock(TeamSearchService.class));
        var context = mock(UserContextBuilder.class);
        when(context.build(any(), any(), any())).thenReturn(Optional.empty());
        service = new AgentService(current, new RoutingWorkflow(), List.of(
                new AgentDefinition("actions", "Prepare platform actions", Set.of(Role.PRACTICANTE, Role.COACH), false, List.of(new com.kodika.kodikalab.agent.app.tools.ActionsTools(actions))),
                new AgentDefinition("teams", "Find groups", Set.of(Role.PRACTICANTE), false, List.of(tools)),
                new AgentDefinition("practice", "Practice programming", Set.of(Role.PRACTICANTE), false, List.of(tools)),
                new AgentDefinition("general", "Conversation", Set.of(Role.PRACTICANTE, Role.COACH), false, List.of())),
                models, clients, new AgentRateLimiter(Clock.systemUTC()), new NavigationWorkflow(), context);
        service.useTeamSearchContext(searches);
        service.usePendingActions(pending);
    }

    private void draft() {
        pending.edit(7,CONVERSATION,com.kodika.kodikalab.agent.app.context.PendingActionStore.Type.JOIN_GROUP,java.util.Map.of("groupName","Equipo A"));
    }
    @Test void noActionPreservesOriginalRouting() {
        answer("general");service.chat(request("Hola"));
        assertThat(prompts().getFirst().getSystemMessage().getText()).doesNotContain("active US-19");
    }
    @Test void continuationReceivesOnlyItsOwnDraftAndConversation() {
        draft();answer("actions");service.chat(request("Ese grupo"));var sent=prompts();
        assertThat(sent.getFirst().getSystemMessage().getText()).contains("active US-19");
        assertThat(sent.getLast().getSystemMessage().getText()).contains("Equipo A","JOIN_GROUP","JSON no confiable");
        assertThat(((ToolCallingChatOptions) sent.getLast().getOptions()).getToolContext()).isNull();
    }
    @Test void generalTopicIsNotCapturedByTheAction() {
        draft();answer("general");assertThat(service.chat(request("Explícame recursión")).agent()).isEqualTo("general");
        assertThat(prompts().getLast().getSystemMessage().getText()).doesNotContain("Equipo A","Borrador actual");
    }
    @Test void teamSearchKeepsItsIndependentContext() {
        draft();searches.update(7,CONVERSATION,"martes",null,null,false);answer("teams");
        assertThat(service.chat(request("Busca otro grupo")).agent()).isEqualTo("teams");
        var sent=prompts();assertThat(sent.getFirst().getSystemMessage().getText()).contains("active US-15","active US-19");
        assertThat(((ToolCallingChatOptions) sent.getLast().getOptions()).getToolContext())
            .containsEntry(TeamSearchContext.CONVERSATION_KEY,CONVERSATION)
            .doesNotContainKey(com.kodika.kodikalab.agent.app.context.PendingActionStore.CONVERSATION_KEY);
        assertThat(sent.getLast().getSystemMessage().getText()).doesNotContain("Equipo A");
    }
    @Test void anotherUserAndConversationCannotInfluenceRouting() {
        pending.edit(8,CONVERSATION,com.kodika.kodikalab.agent.app.context.PendingActionStore.Type.JOIN_GROUP,java.util.Map.of("groupName","Privado"));
        pending.edit(7,"other",com.kodika.kodikalab.agent.app.context.PendingActionStore.Type.JOIN_GROUP,java.util.Map.of());
        answer("general");service.chat(request("Hola"));assertThat(prompts().getFirst().getSystemMessage().getText()).doesNotContain("active US-19");
    }
    @Test void expiredDraftDoesNotChangeRouting() {
        var clock=mock(Clock.class);var start=java.time.Instant.parse("2026-11-30T00:00:00Z");when(clock.instant()).thenReturn(start);
        org.springframework.test.util.ReflectionTestUtils.setField(pending,"clock",clock);draft();when(clock.instant()).thenReturn(start.plusSeconds(300));
        answer("general");service.chat(request("sí"));assertThat(prompts().getFirst().getSystemMessage().getText()).doesNotContain("active US-19");
    }

    @Test void actionsRequireOneStructuredPreparationAndJavaSuppliesTheMissingFields() {
        when(actions.prepare(any(),any(),any())).thenThrow(new com.kodika.kodikalab.common.exception.BadRequestException("Indica borrador o publicación"));
        var tool = new AssistantMessage.ToolCall("call1","function","prepareCreateGroup","{\"name\":\"A\"}");
        var interpreted = new ChatResponse(List.of(new Generation(AssistantMessage.builder().content("").toolCalls(List.of(tool)).build())));
        when(model.call(any(Prompt.class))).thenReturn(response("{\"agent\":\"actions\"}"),interpreted);
        user.setRole(Role.COACH);
        var result=service.chat(request("Crea un grupo A"));
        assertThat(result.message()).isEqualTo("Indica borrador o publicación");
        assertThat(result.action()).isNull();
        verify(actions).prepare(CONVERSATION,com.kodika.kodikalab.agent.app.context.PendingActionStore.Type.CREATE_GROUP,java.util.Map.of("name","A"));
        var sent=prompts();assertThat(((org.springframework.ai.openai.OpenAiChatOptions)sent.getLast().getOptions()).getToolChoice()).isEqualTo("required");
    }

    @Test void incompleteJoinCallsJavaWithEmptyArgumentsInsteadOfInventingAGroup() {
        when(actions.prepare(any(),any(),any())).thenThrow(new com.kodika.kodikalab.common.exception.BadRequestException("Indica el grupo"));
        var tool=new AssistantMessage.ToolCall("call1","function","prepareJoinGroup","{}");
        when(model.call(any(Prompt.class))).thenReturn(response("{\"agent\":\"actions\"}"),
            new ChatResponse(List.of(new Generation(AssistantMessage.builder().content("").toolCalls(List.of(tool)).build()))));
        assertThat(service.chat(request("Quiero unirme, no he elegido grupo")).message()).isEqualTo("Indica el grupo");
        verify(actions).prepare(CONVERSATION,com.kodika.kodikalab.agent.app.context.PendingActionStore.Type.JOIN_GROUP,java.util.Map.of());
        assertThat(prompts().getLast().getSystemMessage().getText()).contains("prepareJoinGroup({})", "no una respuesta conversacional");
    }

    @Test void multipleToolCallsAreRejectedWithoutPreparingAnything() {
        var tool = new AssistantMessage.ToolCall("call1","function","prepareJoinGroup","{}");
        when(model.call(any(Prompt.class))).thenReturn(response("{\"agent\":\"actions\"}"),
            new ChatResponse(List.of(new Generation(AssistantMessage.builder().content("").toolCalls(List.of(tool,tool)).build()))));
        assertThat(service.chat(request("Haz dos acciones")).message()).contains("una sola acción");
        org.mockito.Mockito.verifyNoInteractions(actions);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"{\"maxCapacity\":1.5}","{\"maxCapacity\":\"4\"}","{\"userId\":77}","{\"newAction\":\"true\"}","{\"creationMode\":\"AUTOMATICO\"}"})
    void malformedModelArgumentsNeverReachThePreparationService(String arguments) {
        var tool=new AssistantMessage.ToolCall("call1","function","prepareCreateGroup",arguments);
        when(model.call(any(Prompt.class))).thenReturn(response("{\"agent\":\"actions\"}"),
            new ChatResponse(List.of(new Generation(AssistantMessage.builder().content("").toolCalls(List.of(tool)).build()))));
        user.setRole(Role.COACH);
        assertThat(service.chat(request("Prepara un grupo")).action()).isNull();
        org.mockito.Mockito.verifyNoInteractions(actions);
    }

    @Test void textualConfirmationOfAPendingActionOnlyRemindsAboutTheButtonsWithoutCallingGroq() {
        draft();var entry=pending.active(7,CONVERSATION).orElseThrow();
        pending.ready(entry,new com.kodika.kodikalab.agent.app.context.PendingActionStore.Join(7),"Ingresar A");
        var response=service.chat(request("Sí, confirmo."));
        assertThat(response.message()).contains("botones");assertThat(response.action().status()).isEqualTo("PENDING");
        org.mockito.Mockito.verify(model,org.mockito.Mockito.never()).call(any(Prompt.class));
        org.mockito.Mockito.verifyNoInteractions(actions);
    }

    @SuppressWarnings("unchecked")
    private com.kodika.kodikalab.agent.history.ConversationHistoryService withHistory(
            List<org.springframework.ai.chat.messages.Message> turns) {
        var history = mock(com.kodika.kodikalab.agent.history.ConversationHistoryService.class);
        when(history.recentContext(java.util.UUID.fromString(CONVERSATION))).thenReturn(turns);
        ObjectProvider<com.kodika.kodikalab.agent.history.ConversationHistoryService> provider = mock(ObjectProvider.class);
        ObjectProvider<AgentConcurrencyLimiter> limiter = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(history);
        service.useGuards(provider, limiter, java.time.Duration.ofSeconds(30));
        return history;
    }

    @Test void aDraftIsContinuedThroughAPersistedConversationAndTheTurnsReachTheActionsAgent() {
        var turns = List.<org.springframework.ai.chat.messages.Message>of(
                new org.springframework.ai.chat.messages.UserMessage("Quiero unirme a un grupo"),
                new AssistantMessage("¿A cuál?"));
        var history = withHistory(turns);
        draft();
        var tool = new AssistantMessage.ToolCall("call1", "function", "prepareJoinGroup", "{\"groupName\":\"Equipo A\"}");
        when(actions.prepare(any(), any(), any())).thenThrow(new com.kodika.kodikalab.common.exception.BadRequestException("Indica el grupo"));
        when(model.call(any(Prompt.class))).thenReturn(response("{\"agent\":\"actions\"}"),
                new ChatResponse(List.of(new Generation(AssistantMessage.builder().content("").toolCalls(List.of(tool)).build()))));

        var result = service.chat(request("El grupo Equipo A"));

        assertThat(result.conversationId()).isEqualTo(CONVERSATION);
        verify(history).requireOwned(user, java.util.UUID.fromString(CONVERSATION));
        verify(actions).prepare(CONVERSATION, com.kodika.kodikalab.agent.app.context.PendingActionStore.Type.JOIN_GROUP,
                java.util.Map.of("groupName", "Equipo A"));
        var sent = prompts();
        assertThat(sent.getFirst().getInstructions()).extracting(m -> m.getText()).contains("¿A cuál?");
        assertThat(sent.getLast().getInstructions()).extracting(m -> m.getText())
                .contains("Quiero unirme a un grupo", "¿A cuál?");
        assertThat(sent.getLast().getSystemMessage().getText()).contains("Equipo A", "JOIN_GROUP");
        verify(history).record(user, java.util.UUID.fromString(CONVERSATION), "El grupo Equipo A", result);
    }

    @Test void aTextualConfirmationInAPersistedConversationIsSavedAndNeverExecutes() {
        var history = withHistory(List.of());
        draft();var entry = pending.active(7, CONVERSATION).orElseThrow();
        pending.ready(entry, new com.kodika.kodikalab.agent.app.context.PendingActionStore.Join(7), "Ingresar A");

        var result = service.chat(request("Sí, confirmo."));

        assertThat(result.message()).contains("botones");
        verify(history).record(user, java.util.UUID.fromString(CONVERSATION), "Sí, confirmo.", result);
        org.mockito.Mockito.verifyNoInteractions(actions);
        assertThat(pending.active(7, CONVERSATION)).get().extracting(e -> e.state())
                .isEqualTo(com.kodika.kodikalab.agent.app.context.PendingActionStore.State.PENDING);
        assertThat(pending.active(8, CONVERSATION)).isEmpty();
    }

    private ChatRequest request(String message) { return new ChatRequest(message, CONVERSATION, null); }
    private void answer(String agent) {
        when(model.call(any(Prompt.class))).thenReturn(response("{\"agent\":\"" + agent + "\"}"), response("Respuesta"));
    }
    private ChatResponse response(String text) { return new ChatResponse(List.of(new Generation(new AssistantMessage(text)))); }
    private List<Prompt> prompts() {
        var captor = ArgumentCaptor.forClass(Prompt.class); verify(model, times(2)).call(captor.capture()); return captor.getAllValues();
    }
}
