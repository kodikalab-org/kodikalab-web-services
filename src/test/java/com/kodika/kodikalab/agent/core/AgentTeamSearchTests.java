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

class AgentTeamSearchTests {
    private static final String CONVERSATION = "6d778b44-a0fc-4eb8-bcd1-b6f13f743217";
    private final ChatModel model = mock(ChatModel.class);
    private final CurrentUserResolver current = mock(CurrentUserResolver.class);
    private final User user = new User();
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
                new AgentDefinition("teams", "Find groups", Set.of(Role.PRACTICANTE), false, List.of(tools)),
                new AgentDefinition("practice", "Practice programming", Set.of(Role.PRACTICANTE), false, List.of(tools)),
                new AgentDefinition("general", "Conversation", Set.of(Role.PRACTICANTE, Role.COACH), false, List.of())),
                models, clients, new AgentRateLimiter(Clock.systemUTC()), new NavigationWorkflow(), context);
        service.useTeamSearchContext(searches);
    }

    @Test void noContextPreservesTheOriginalRoutingPrompt() {
        answer("general");
        assertThat(service.chat(request("Hola")).agent()).isEqualTo("general");
        assertThat(prompts().getFirst().getSystemMessage().getText()).doesNotContain("active US-15");
    }

    @Test void activeContextHelpsContinuationsAndPassesOnlyServerConversationToTeams() {
        searches.update(7, CONVERSATION, "martes", null, null, false); answer("teams");
        assertThat(service.chat(request("Div3")).agent()).isEqualTo("teams");
        var sent = prompts();
        assertThat(sent.getFirst().getSystemMessage().getText()).contains("active US-15", "Do not force teams");
        var options = (ToolCallingChatOptions) sent.getLast().getOptions();
        assertThat(options.getToolContext()).containsEntry(TeamSearchContext.CONVERSATION_KEY, CONVERSATION);
    }

    @Test void activeSearchDoesNotCaptureAChangeToGeneralConversation() {
        searches.update(7, CONVERSATION, "martes", null, null, false); answer("general");
        assertThat(service.chat(request("Explícame recursión")).agent()).isEqualTo("general");
        assertThat(prompts().getLast().getSystemMessage().getText()).doesNotContain("searchTeams", "active US-15");
    }

    @Test void anotherSpecializedAgentKeepsItsOwnToolContext() {
        searches.update(7, CONVERSATION, "martes", null, null, false); answer("practice");
        assertThat(service.chat(request("Recomiéndame un problema")).agent()).isEqualTo("practice");
        assertThat(((ToolCallingChatOptions) prompts().getLast().getOptions()).getToolContext())
                .doesNotContainKey(TeamSearchContext.CONVERSATION_KEY);
    }

    @Test void contextOfAnotherUserOrConversationCannotAffectRouting() {
        searches.update(8, CONVERSATION, "martes", null, null, false);
        searches.update(7, "another", "martes", null, null, false); answer("general");
        service.chat(request("Hola"));
        assertThat(prompts().getFirst().getSystemMessage().getText()).doesNotContain("active US-15");
    }

    @Test void unavailableOrExpiredContextDoesNotChangeRouting() {
        var clock = mock(Clock.class);
        var start = java.time.Instant.parse("2026-11-30T00:00:00Z");
        when(clock.instant()).thenReturn(start);
        org.springframework.test.util.ReflectionTestUtils.setField(searches, "clock", clock);
        searches.update(7, CONVERSATION, "martes", null, null, false);
        when(clock.instant()).thenReturn(start.plusSeconds(900));
        answer("general"); service.chat(request("Div3"));
        assertThat(prompts().getFirst().getSystemMessage().getText()).doesNotContain("active US-15");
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
