package com.kodika.kodikalab.agent.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.kodika.kodikalab.agent.app.context.UserContextBuilder;
import com.kodika.kodikalab.agent.app.navigation.NavigationWorkflow;
import com.kodika.kodikalab.agent.core.conversation.ChatRequest;
import com.kodika.kodikalab.agent.core.routing.RoutingWorkflow;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What really travels to the provider, through the real client against a local server that imitates it. */
class AgentModelSplitTests {
    static class SampleTools {
        int calls;

        @Tool(description = "Sample")
        public String sample() {
            calls++;
            return "ok";
        }
    }

    private record Reply(int status, String body) {
    }

    private final Deque<Reply> replies = new ArrayDeque<>();
    private final List<JsonNode> requests = new ArrayList<>();
    private final SampleTools tools = new SampleTools();
    private final CurrentUserResolver currentUser = mock(CurrentUserResolver.class);
    private HttpServer server;
    private AgentService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void providerAndService() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(JsonMapper.builder().build()
                    .readTree(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            Reply reply = replies.remove();
            byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            if (reply.status() == 429) {
                exchange.getResponseHeaders().add("retry-after", "1");
            }
            exchange.sendResponseHeaders(reply.status(), body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        ChatModel model = OpenAiChatModel.builder().options(OpenAiChatOptions.builder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1").apiKey("test-key")
                .model("fast-model").maxRetries(3).extraBody(Map.of("include_reasoning", false)).build()).build();
        ObjectProvider<ChatModel> models = mock(ObjectProvider.class);
        when(models.getIfAvailable()).thenReturn(model);
        ObjectProvider<ChatClient.Builder> clients = mock(ObjectProvider.class);
        when(clients.getObject()).thenAnswer(call -> ChatClient.builder(model));
        User user = mock(User.class);
        when(user.getId()).thenReturn(5);
        when(user.getRole()).thenReturn(Role.COACH);
        when(user.getStatus()).thenReturn(UserStatus.ACTIVO);
        when(currentUser.currentUser()).thenReturn(user);
        UserContextBuilder context = mock(UserContextBuilder.class);
        when(context.build(any(), any(), any())).thenReturn(Optional.empty());
        service = new AgentService(currentUser, new RoutingWorkflow(),
                List.of(new AgentDefinition("insights", "Team performance", Set.of(Role.COACH), false,
                                List.of(tools)),
                        new AgentDefinition("general", "Conversation", Set.of(Role.COACH), false, List.of())),
                models, clients, new AgentRateLimiter(Clock.systemUTC()), new NavigationWorkflow(), context);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void theRouterStaysFastAndEveryToolRoundUsesTheReasoningModel() {
        service.useReasoningModel("reasoning-model", "low");
        replies.add(text("{\"agent\":\"insights\"}"));
        replies.add(toolCall("sample"));
        replies.add(text("Listo"));

        var response = service.chat(new ChatRequest("¿Qué practicamos?", null, null));

        assertThat(response.message()).isEqualTo("Listo");
        assertThat(tools.calls).isEqualTo(1);
        assertThat(requests).extracting(request -> request.path("model").asString())
                .containsExactly("fast-model", "reasoning-model", "reasoning-model");
        assertThat(requests.getFirst().has("reasoning_effort")).isFalse();
        assertThat(requests.subList(1, 3)).allSatisfy(request -> {
            assertThat(request.path("reasoning_effort").asString()).isEqualTo("low");
            assertThat(request.path("tools").size()).isEqualTo(1);
        });
        // Groq rejects the second tool round if the reasoning comes back, so this must survive the override.
        assertThat(requests).allSatisfy(request ->
                assertThat(request.path("include_reasoning").asBoolean(true)).isFalse());
    }

    @Test
    void withoutAReasoningModelEverythingUsesTheConfiguredOne() {
        replies.add(text("{\"agent\":\"insights\"}"));
        replies.add(text("Listo"));

        service.chat(new ChatRequest("¿Qué practicamos?", null, null));

        assertThat(requests).allSatisfy(request -> {
            assertThat(request.path("model").asString()).isEqualTo("fast-model");
            assertThat(request.has("reasoning_effort")).isFalse();
        });
    }

    @Test
    void conversationStaysOnTheFastModel() {
        service.useReasoningModel("reasoning-model", "low");
        replies.add(text("{\"agent\":\"general\"}"));
        replies.add(text("Hola"));

        service.chat(new ChatRequest("hola", null, null));

        assertThat(requests).extracting(request -> request.path("model").asString())
                .containsOnly("fast-model");
    }

    @Test
    void aRateLimitInTheMiddleOfTheToolLoopIsWaitedOutWithoutRunningTheToolAgain() {
        service.useReasoningModel("reasoning-model", "low");
        replies.add(text("{\"agent\":\"insights\"}"));
        replies.add(toolCall("sample"));
        replies.add(new Reply(429, "{\"error\":{\"message\":\"rate limit\"}}"));
        replies.add(text("Listo"));
        long start = System.nanoTime();

        var response = service.chat(new ChatRequest("¿Qué practicamos?", null, null));

        assertThat(response.message()).isEqualTo("Listo");
        assertThat(tools.calls).isEqualTo(1);
        assertThat(java.time.Duration.ofNanos(System.nanoTime() - start))
                .isGreaterThanOrEqualTo(java.time.Duration.ofMillis(900));
    }

    private static Reply text(String content) {
        return completion("{\"role\":\"assistant\",\"content\":" + JsonMapper.builder().build()
                .writeValueAsString(content) + "}", "stop");
    }

    private static Reply toolCall(String name) {
        return completion("{\"role\":\"assistant\",\"content\":null,\"tool_calls\":[{\"id\":\"call_1\","
                + "\"type\":\"function\",\"function\":{\"name\":\"" + name + "\",\"arguments\":\"{}\"}}]}",
                "tool_calls");
    }

    private static Reply completion(String message, String finishReason) {
        return new Reply(200, "{\"id\":\"c1\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"m\","
                + "\"choices\":[{\"index\":0,\"message\":" + message + ",\"finish_reason\":\"" + finishReason
                + "\"}],\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}");
    }
}
