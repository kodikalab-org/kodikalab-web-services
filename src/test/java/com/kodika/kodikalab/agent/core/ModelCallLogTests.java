package com.kodika.kodikalab.agent.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.kodika.kodikalab.agent.app.context.UserContextBuilder;
import com.kodika.kodikalab.agent.app.navigation.NavigationWorkflow;
import com.kodika.kodikalab.agent.core.conversation.ChatRequest;
import com.kodika.kodikalab.agent.core.routing.RoutingWorkflow;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.beans.factory.ObjectProvider;

/** S3: one line per model call, including every round of the tool loop, and never any text. */
class ModelCallLogTests {
    static class SampleTools {
        @Tool(name = "sample", description = "Sample")
        public String sample() {
            return "tool-result-text";
        }
    }

    private final Logger logger = (Logger) LoggerFactory.getLogger("com.kodika.kodikalab.agent");
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final ChatModel model = mock(ChatModel.class);

    @BeforeEach
    void capture() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void release() {
        logger.detachAppender(appender);
    }

    @Test
    @SuppressWarnings("unchecked")
    void eachModelCallLogsStepAgentTokensAndTimeButNoText() {
        var currentUser = mock(CurrentUserResolver.class);
        var user = mock(User.class);
        when(user.getId()).thenReturn(5);
        when(user.getRole()).thenReturn(Role.COACH);
        when(user.getStatus()).thenReturn(UserStatus.ACTIVO);
        when(currentUser.currentUser()).thenReturn(user);
        ObjectProvider<ChatModel> models = mock(ObjectProvider.class);
        when(models.getIfAvailable()).thenReturn(model);
        ObjectProvider<ChatClient.Builder> clients = mock(ObjectProvider.class);
        when(clients.getObject()).thenAnswer(invocation -> ChatClient.builder(model));
        when(model.getOptions()).thenReturn(ToolCallingChatOptions.builder().build());
        when(model.call(any(Prompt.class))).thenReturn(
                answer(new AssistantMessage("{\"agent\":\"insights\"}"), 11, 2),
                answer(AssistantMessage.builder().content("").toolCalls(List.of(
                        new AssistantMessage.ToolCall("c1", "function", "sample", "{}"))).build(), 21, 3),
                answer(new AssistantMessage("secret-answer-text"), 31, 4));
        var agent = new AgentDefinition("insights", "Team performance", Set.of(Role.COACH), false,
                List.of(new SampleTools()));
        var service = new AgentService(currentUser, new RoutingWorkflow(), List.of(agent), models, clients,
                new AgentRateLimiter(Clock.systemUTC()), new NavigationWorkflow(),
                new UserContextBuilder(null, null));

        service.chat(new ChatRequest("secret-message-text", null, null));

        List<String> lines = appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                .filter(line -> line.startsWith("AI call")).toList();
        assertThat(lines).hasSize(3);
        assertThat(lines.get(0)).contains("step=router", "promptTokens=11", "completionTokens=2")
                .containsPattern("elapsedMs=\\d+");
        assertThat(lines.get(1)).contains("step=agent", "agent=insights", "promptTokens=21", "completionTokens=3");
        assertThat(lines.get(2)).contains("step=agent", "agent=insights", "promptTokens=31", "completionTokens=4");
        assertThat(String.join("\n", lines)).doesNotContain("secret-message-text", "secret-answer-text",
                "tool-result-text");
    }

    private static ChatResponse answer(AssistantMessage message, int prompt, int completion) {
        return new ChatResponse(List.of(new Generation(message)),
                ChatResponseMetadata.builder().usage(new DefaultUsage(prompt, completion)).build());
    }
}
