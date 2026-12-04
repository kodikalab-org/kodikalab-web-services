package com.kodika.kodikalab.agent.core;

import com.kodika.kodikalab.agent.app.context.UserContextBuilder;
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
import java.util.Locale;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.i18n.LocaleContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** With a conversational agent in the catalog, no message ends in a canned refusal. */
class AgentConversationTests {
    static class SampleTools {
        @Tool(name = "secretReport", description = "Sample")
        public String report() {
            return "ok";
        }
    }

    static class FaqSample {
        @Tool(name = "searchFaq", description = "Sample FAQ")
        public String faq(String query) {
            return "FAQ";
        }
    }

    private final ChatModel model = mock(ChatModel.class);
    private final User user = mock(User.class);
    private AgentService service;

    @AfterEach
    void forgetTheRequestLocale() {
        LocaleContextHolder.resetLocaleContext();
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void catalogWithAConversationalAgent() {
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
        var both = Set.of(Role.COACH, Role.PRACTICANTE);
        var agents = List.of(
                new AgentDefinition("insights", "Team performance", Set.of(Role.COACH), false,
                        List.of(new SampleTools())),
                new AgentDefinition("teams", "Search training groups", Set.of(Role.PRACTICANTE), false, List.of()),
                new AgentDefinition("info", "How to use the platform", both, true, List.of(new FaqSample())),
                new AgentDefinition(AgentService.CONVERSATION_AGENT, "Conversation", both, false, List.of()));
        service = new AgentService(currentUser, new RoutingWorkflow(), agents, models, clients,
                new AgentRateLimiter(Clock.systemUTC()), new NavigationWorkflow(),
                new UserContextBuilder(null, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"agent\":\"general\"}", "{\"agent\":\"none\"}", "{\"agent\":\"drop-database\"}",
            "I would pick the general one"})
    void theConversationalAgentAnswersWhatNoOtherAgentTakes(String routing) {
        modelAnswers(routing, "La programación dinámica reutiliza subproblemas.");

        var response = chat("¿Qué es la programación dinámica?");

        assertThat(response.agent()).isEqualTo("general");
        assertThat(response.message()).isEqualTo("La programación dinámica reutiliza subproblemas.");
        assertThat(conversationPrompt().getSystemMessage().getText())
                .contains("## Especialidad", "Responde siempre en español")
                .doesNotContain("máximo de tres frases", "todavía no está disponible para realizarse");
    }

    @ParameterizedTest
    @ValueSource(strings = {"general", "info"})
    void theAssistantAnswersInSpanishEvenWhenTheBrowserAsksForEnglish(String agent) {
        LocaleContextHolder.setLocale(Locale.US);
        modelAnswers("{\"agent\":\"" + agent + "\"}", "Puedo ayudarte con esto.");

        chat("¿Qué funcionalidades tienes?");

        assertThat(conversationPrompt().getSystemMessage().getText())
                .contains("Responde siempre en español latinoamericano, salvo que el mensaje de la persona esté "
                        + "escrito en otro idioma; en ese caso responde en ese idioma.")
                .doesNotContain("Always answer in English");
    }

    @Test
    void aFunctionWithoutToolsIsDiscussedButAnnouncedAsUnavailable() {
        modelAnswers("{\"agent\":\"teams\"}", "Todavía no puedo buscar grupos, pero te cuento qué considerar.");

        assertThat(chat("Busco un grupo los sábados").agent()).isEqualTo("general");
        assertThat(conversationPrompt().getSystemMessage().getText())
                .contains("Search training groups", "todavía no está disponible para realizarse");
    }

    @Test
    void howToUseThePlatformIsAnsweredByTheInfoAgentFromItsFaqToolAndNotFromAStaticGuide() {
        modelAnswers("{\"agent\":\"info\"}", "Pulsa Unirme.\n\nFuente: «¿Cómo me uno a un grupo?»");

        var response = chat("¿Cómo me uno a un grupo?");

        assertThat(response.agent()).isEqualTo("info");
        assertThat(response.message()).contains("¿Cómo me uno a un grupo?");
        var prompt = conversationPrompt();
        assertThat(prompt.getSystemMessage().getText()).contains("searchFaq", "No completes con conocimiento general")
                .doesNotContain("Guía de KodikaLab: KodikaLab es una plataforma", "todavía no está disponible para realizarse");
        var options = (ToolCallingChatOptions) prompt.getOptions();
        assertThat(options.getToolCallbacks()).isNotEmpty();
    }

    @Test
    void anotherRolesFunctionIsNeverRunNorItsToolsOffered() {
        modelAnswers("{\"agent\":\"insights\"}", "Puedo explicarte cómo practicar.");

        assertThat(chat("¿Qué debería practicar?").agent()).isEqualTo("general");
        var prompt = conversationPrompt();
        assertThat(prompt.getSystemMessage().getText()).contains("La persona es practicante");
        var options = (ToolCallingChatOptions) prompt.getOptions();
        // Spring AI leaves the list unset when no tool is offered.
        assertThat(options.getToolCallbacks()).isNullOrEmpty();
    }

    @Test
    void theRouterOnlyListsTheAgentsOfTheUsersRole() {
        modelAnswers("{\"agent\":\"general\"}", "Hola");

        chat("Hola");

        assertThat(sentPrompts().getFirst().getSystemMessage().getText())
                .contains("- teams:", "- general:").doesNotContain("insights", "Team performance");
    }

    private List<Prompt> sentPrompts() {
        var prompts = ArgumentCaptor.forClass(Prompt.class);
        verify(model, times(2)).call(prompts.capture());
        return prompts.getAllValues();
    }

    private com.kodika.kodikalab.agent.app.dto.AgentResponse chat(String message) {
        return service.chat(new ChatRequest(message, null, 7));
    }

    private Prompt conversationPrompt() {
        var prompts = ArgumentCaptor.forClass(Prompt.class);
        verify(model, times(2)).call(prompts.capture());
        return prompts.getAllValues().getLast();
    }

    private void modelAnswers(String... texts) {
        var responses = Arrays.stream(texts)
                .map(text -> new ChatResponse(List.of(new Generation(new AssistantMessage(text)))))
                .toArray(ChatResponse[]::new);
        when(model.call(org.mockito.ArgumentMatchers.any(Prompt.class)))
                .thenReturn(responses[0], Arrays.copyOfRange(responses, 1, responses.length));
    }
}
