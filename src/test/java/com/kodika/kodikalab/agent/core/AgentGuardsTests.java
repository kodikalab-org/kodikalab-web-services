package com.kodika.kodikalab.agent.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.kodika.kodikalab.agent.app.context.UserContextBuilder;
import com.kodika.kodikalab.agent.app.navigation.NavigationWorkflow;
import com.kodika.kodikalab.agent.core.conversation.ChatRequest;
import com.kodika.kodikalab.agent.core.routing.RoutingWorkflow;
import com.kodika.kodikalab.agent.history.ConversationHistoryService;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.common.exception.ServiceUnavailableException;
import com.kodika.kodikalab.common.exception.TooManyRequestsException;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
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

/** Time budget, provider limits, global cap and pass-through of platform rules. */
class AgentGuardsTests {
    /** Same simple name as the OpenAI SDK exception for HTTP 429. */
    static class RateLimitException extends RuntimeException {
        RateLimitException() {
            super("429");
        }
    }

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
        when(user.getRole()).thenReturn(Role.PRACTICANTE);
        when(user.getStatus()).thenReturn(UserStatus.ACTIVO);
        when(currentUser.currentUser()).thenReturn(user);
        when(models.getIfAvailable()).thenReturn(model);
        when(model.getOptions()).thenReturn(ToolCallingChatOptions.builder().build());
        when(clients.getObject()).thenAnswer(invocation -> ChatClient.builder(model));
        var agents = List.of(new AgentDefinition(AgentService.CONVERSATION_AGENT, "Conversation",
                Set.of(Role.COACH, Role.PRACTICANTE), false, List.of()));
        service = new AgentService(currentUser, new RoutingWorkflow(), agents, models, clients,
                new AgentRateLimiter(Clock.systemUTC()), new NavigationWorkflow(),
                new UserContextBuilder(null, null));
    }

    @SuppressWarnings("unchecked")
    private void guards(AgentConcurrencyLimiter limiter, Duration deadline) {
        ObjectProvider<ConversationHistoryService> none = mock(ObjectProvider.class);
        ObjectProvider<AgentConcurrencyLimiter> limiters = mock(ObjectProvider.class);
        when(limiters.getIfAvailable()).thenReturn(limiter);
        service.useGuards(none, limiters, deadline);
    }

    @Test
    void anExpiredDeadlineStopsBeforeAnyProviderCall() {
        guards(null, Duration.ZERO);

        assertThatThrownBy(() -> service.chat(new ChatRequest("hola", null, null)))
                .isInstanceOf(AgentTimeoutException.class)
                .hasMessage("El asistente tardó demasiado en responder. Intenta con una pregunta más concreta.");
        verify(model, never()).call(any(Prompt.class));
    }

    @Test
    void theDeadlineIsClearedAfterEachMessage() {
        guards(null, Duration.ZERO);
        assertThatThrownBy(() -> service.chat(new ChatRequest("hola", null, null)))
                .isInstanceOf(AgentTimeoutException.class);

        // A later check on the same thread must not inherit the expired deadline.
        AgentDeadline.check();
    }

    @Test
    void aProviderRateLimitThatSurvivesRetriesIsATooManyRequestsWithItsOwnMessage() {
        guards(null, Duration.ofSeconds(75));
        when(model.call(any(Prompt.class))).thenThrow(new RuntimeException("wrapped", new RateLimitException()));

        assertThatThrownBy(() -> service.chat(new ChatRequest("hola", null, null)))
                .isInstanceOf(TooManyRequestsException.class)
                .hasMessage(AgentService.PROVIDER_BUSY);
    }

    @Test
    void anyOtherProviderFailureIsStillTheOutageMessage() {
        guards(null, Duration.ofSeconds(75));
        when(model.call(any(Prompt.class))).thenThrow(new IllegalStateException("boom"));

        assertThatThrownBy(() -> service.chat(new ChatRequest("hola", null, null)))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasMessage("El asistente de IA no está disponible. Intenta más tarde");
    }

    @Test
    void aPlatformRuleKeepsItsOwnMessage() {
        guards(null, Duration.ofSeconds(75));
        when(model.call(any(Prompt.class))).thenThrow(new RuntimeException("tool failed",
                new ForbiddenException("No perteneces a este grupo")));

        assertThatThrownBy(() -> service.chat(new ChatRequest("hola", null, null)))
                .isInstanceOf(ForbiddenException.class).hasMessage("No perteneces a este grupo");
    }

    @Test
    void theGlobalCapRejectsWhenSaturatedAndFreesThePermitAfterwards() {
        var limiter = new AgentConcurrencyLimiter(1);
        guards(limiter, Duration.ofSeconds(75));
        when(model.call(any(Prompt.class))).thenReturn(
                new ChatResponse(List.of(new Generation(new AssistantMessage("{\"agent\":\"general\"}")))),
                new ChatResponse(List.of(new Generation(new AssistantMessage("Hola")))));

        try (var held = limiter.acquire()) {
            assertThatThrownBy(() -> service.chat(new ChatRequest("hola", null, null)))
                    .isInstanceOf(ServiceUnavailableException.class).hasMessage(AgentConcurrencyLimiter.BUSY);
        }
        assertThat(service.chat(new ChatRequest("hola", null, null)).message()).isEqualTo("Hola");
        // The permit was released after the answer, so the next one is accepted too.
        limiter.acquire().close();
    }
}
