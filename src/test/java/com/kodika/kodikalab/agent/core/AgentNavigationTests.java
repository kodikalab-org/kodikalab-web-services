package com.kodika.kodikalab.agent.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.kodika.kodikalab.agent.app.AgentCatalog;
import com.kodika.kodikalab.agent.app.context.UserContextBuilder;
import com.kodika.kodikalab.agent.app.dto.AgentResponse;
import com.kodika.kodikalab.agent.app.dto.NavigationInfo;
import com.kodika.kodikalab.agent.app.navigation.NavigationDestination;
import com.kodika.kodikalab.agent.app.navigation.NavigationWorkflow;
import com.kodika.kodikalab.agent.core.conversation.ChatRequest;
import com.kodika.kodikalab.agent.core.routing.RoutingWorkflow;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.beans.factory.ObjectProvider;

/** S8: the model only picks a key; Java decides whether and where to navigate. */
class AgentNavigationTests {
    private final ChatModel model = mock(ChatModel.class);
    private final User user = mock(User.class);
    private AgentService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void service() {
        var currentUser = mock(CurrentUserResolver.class);
        ObjectProvider<ChatModel> models = mock(ObjectProvider.class);
        ObjectProvider<ChatClient.Builder> clients = mock(ObjectProvider.class);
        when(user.getId()).thenReturn(5);
        when(user.getRole()).thenReturn(Role.COACH);
        when(user.getStatus()).thenReturn(UserStatus.ACTIVO);
        when(currentUser.currentUser()).thenReturn(user);
        when(models.getIfAvailable()).thenReturn(model);
        when(model.getOptions()).thenReturn(ToolCallingChatOptions.builder().build());
        when(clients.getObject()).thenAnswer(invocation -> ChatClient.builder(model));
        UserContextBuilder context = mock(UserContextBuilder.class);
        when(context.build(any(), any(), any())).thenReturn(Optional.empty());
        var catalog = new AgentCatalog();
        service = new AgentService(currentUser, new RoutingWorkflow(),
                List.of(catalog.navigationAgent(), catalog.generalAgent()), models, clients,
                new AgentRateLimiter(Clock.systemUTC()), new NavigationWorkflow(), context);
    }

    @Test
    void aKnownDestinationNavigatesWithAFixedMessage() {
        modelAnswers("{\"agent\":\"navigation\"}", "{\"destination\":\"groups\"}");

        var response = chat("Muévete a la página de grupos");

        assertThat(response.agent()).isEqualTo("navigation");
        assertThat(response.navigation()).isEqualTo(new NavigationInfo("GROUPS", "Grupos"));
        assertThat(response.message()).isEqualTo("Te llevo a Grupos.");
        assertThat(response.navigationOptions()).isNull();
        // One call to route and one to pick the key: no tool loop and no tools offered.
        var prompts = prompts();
        var options = prompts.getLast().getOptions();
        assertThat(options instanceof ToolCallingChatOptions tools ? tools.getToolCallbacks() : List.of())
                .isNullOrEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"destination\":\"none\"}", "{\"destination\":\"https://evil.test\"}",
            "{\"destination\":null}", "I would go to the groups page"})
    void anUnknownOrUnreadableChoiceOffersOptionsInsteadOfNavigating(String choice) {
        modelAnswers("{\"agent\":\"navigation\"}", choice);

        var response = chat("Llévame allá");

        assertThat(response.navigation()).isNull();
        assertThat(response.navigationOptions()).extracting(NavigationInfo::destination)
                .contains("HOME", "GROUPS", "CREATE_GROUP").doesNotContain("PROGRESS", "RANKING", "LAST_CHART");
        assertThat(response.message()).endsWith("?").doesNotContain("evil");
    }

    @Test
    void aDestinationOfTheOtherRoleDoesNotNavigateAndSaysSo() {
        modelAnswers("{\"agent\":\"navigation\"}", "{\"destination\":\"PROGRESS\"}");

        var response = chat("Llévame a mi progreso");

        assertThat(response.navigation()).isNull();
        assertThat(response.navigationOptions()).isNull();
        assertThat(response.message()).contains("Progreso", "no está disponible para tu rol");
    }

    @Test
    void aPractitionerCannotReachACoachPage() {
        when(user.getRole()).thenReturn(Role.PRACTICANTE);
        modelAnswers("{\"agent\":\"navigation\"}", "{\"destination\":\"CREATE_GROUP\"}");

        assertThat(chat("Quiero crear un grupo").navigation()).isNull();
    }

    @Test
    void eachRoleHasTheDestinationsOfTheContract() {
        assertThat(NavigationDestination.of(Role.COACH)).extracting(Enum::name).containsExactlyInAnyOrder("HOME",
                "GROUPS", "PROFILE", "ASSIGNED_PROBLEMS", "CONTESTS", "LAST_CHART", "CREATE_GROUP",
                "GROUP_REQUESTS", "OFFICIAL_RESULTS", "RESOURCES", "ASSIGN_PROBLEMS", "PERFORMANCE", "HOME_PENDING_REQUESTS", "HOME_WEAK_TOPICS",
                "HOME_MY_TEAMS", "HOME_UPCOMING_CONTESTS");
        assertThat(NavigationDestination.of(Role.PRACTICANTE)).extracting(Enum::name).containsExactlyInAnyOrder(
                "HOME", "GROUPS", "RANKING", "PROFILE", "ASSIGNED_PROBLEMS", "CONTESTS", "LAST_CHART", "PROGRESS",
                "RESOURCES", "HOME_RECOMMENDED", "HOME_PROGRESS", "HOME_MY_GROUPS");
    }

    private AgentResponse chat(String message) {
        return service.chat(new ChatRequest(message, null, null));
    }

    private List<Prompt> prompts() {
        var prompts = ArgumentCaptor.forClass(Prompt.class);
        verify(model, times(2)).call(prompts.capture());
        return prompts.getAllValues();
    }

    private void modelAnswers(String... texts) {
        var responses = Arrays.stream(texts)
                .map(text -> new ChatResponse(List.of(new Generation(new AssistantMessage(text)))))
                .toArray(ChatResponse[]::new);
        when(model.call(any(Prompt.class)))
                .thenReturn(responses[0], Arrays.copyOfRange(responses, 1, responses.length));
    }
}
