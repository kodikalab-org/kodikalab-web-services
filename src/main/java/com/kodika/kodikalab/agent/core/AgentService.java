package com.kodika.kodikalab.agent.core;

import com.kodika.kodikalab.agent.app.context.UserContextBuilder;
import com.kodika.kodikalab.agent.app.dto.AgentResponse;
import com.kodika.kodikalab.agent.app.navigation.NavigationWorkflow;
import com.kodika.kodikalab.agent.app.dto.ResponseData;
import com.kodika.kodikalab.agent.core.conversation.ChatRequest;
import com.kodika.kodikalab.agent.history.ConversationHistoryService;
import com.kodika.kodikalab.agent.core.routing.RoutingWorkflow;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.common.exception.ServiceUnavailableException;
import com.kodika.kodikalab.common.exception.TooManyRequestsException;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.model.tool.ToolCallLimitExceededException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

/**
 * Orquesta un mensaje: comprueba la cuenta y el límite, pide al router el agente, valida el rol en código y ejecuta el
 * agente con sus tools. Se ejecuta en el hilo de la petición, así que las tools ven la sesión actual.
 * <p>
 * Cada intercambio se guarda en el historial de la persona y los últimos turnos de la conversación viajan al modelo.
 * Un mensaje tiene un tiempo total y un tope global de mensajes simultáneos.
 */
@Service
public class AgentService {
    private static final Logger log = LoggerFactory.getLogger(AgentService.class);
    private static final String NONE = "none";
    /** Agent without tools that converses about whatever no other agent can take. */
    public static final String CONVERSATION_AGENT = "general";
    /** Agent without tools whose single structured answer Java turns into an allowed destination. */
    public static final String NAVIGATION_AGENT = "navigation";
    static final String PROVIDER_BUSY = "El proveedor de IA recibió demasiadas consultas. Espera unos segundos e "
            + "inténtalo de nuevo";
    /** Agent without tools whose questions are answered with the static platform guide. */
    public static final String INFO_AGENT = "info";
    private static final String NO_ANSWER = "No pude redactar una respuesta. Intenta reformular tu pregunta.";

    private final CurrentUserResolver currentUserResolver;
    private final RoutingWorkflow routing;
    private final List<AgentDefinition> agents;
    private final ObjectProvider<ChatModel> chatModels;
    private final ObjectProvider<ChatClient.Builder> chatClients;
    private final AgentRateLimiter rateLimiter;
    private final NavigationWorkflow navigation;
    private final UserContextBuilder userContext;
    /** Model for the agents that reason with tools; empty keeps the configured one. */
    private String reasoningModel = "";
    private String reasoningEffort = "";
    private ConversationHistoryService history;
    private AgentConcurrencyLimiter concurrency;
    private Duration deadline = Duration.ofSeconds(75);

    public AgentService(CurrentUserResolver currentUserResolver, RoutingWorkflow routing, List<AgentDefinition> agents,
                        ObjectProvider<ChatModel> chatModels, ObjectProvider<ChatClient.Builder> chatClients,
                        AgentRateLimiter rateLimiter, NavigationWorkflow navigation,
                        UserContextBuilder userContext) {
        this.currentUserResolver = currentUserResolver;
        this.routing = routing;
        this.agents = List.copyOf(agents);
        this.chatModels = chatModels;
        this.chatClients = chatClients;
        this.rateLimiter = rateLimiter;
        this.navigation = navigation;
        this.userContext = userContext;
    }

    /**
     * The router, navigation and conversation keep the configured model, which should be the fast one. Only the agents
     * with tools use this one, so most of their tokens go to a different model.
     */
    @Autowired
    void useReasoningModel(@Value("${kodikalab.agent.reasoning.model:}") String model,
                           @Value("${kodikalab.agent.reasoning.effort:}") String effort) {
        this.reasoningModel = model.strip();
        this.reasoningEffort = effort.strip();
    }

    /** Optional collaborators: without them a message is served with no history, no global cap and the default deadline. */
    @Autowired
    void configureGuards(ObjectProvider<ConversationHistoryService> history,
                         ObjectProvider<AgentConcurrencyLimiter> limiter,
                         @Value("${kodikalab.agent.deadline:75s}") String deadline) {
        useGuards(history, limiter, DurationStyle.detectAndParse(deadline.strip()));
    }

    void useGuards(ObjectProvider<ConversationHistoryService> history, ObjectProvider<AgentConcurrencyLimiter> limiter,
                   Duration deadline) {
        this.history = history.getIfAvailable();
        this.concurrency = limiter.getIfAvailable();
        this.deadline = deadline;
    }

    public AgentResponse chat(ChatRequest request) {
        User user = currentUserResolver.currentUser();
        if (user.getStatus() != UserStatus.ACTIVO) {
            throw new ForbiddenException("La cuenta no está activa");
        }
        ChatModel model = chatModels.getIfAvailable();
        if (model == null) {
            throw new ServiceUnavailableException("El asistente de IA está desactivado");
        }
        // Checked before the per-user limit so a request the server rejects does not use up the quota of the person.
        try (AgentConcurrencyLimiter.Permit ignored = concurrency == null ? () -> { } : concurrency.acquire()) {
            rateLimiter.acquire(user.getId());
            return converse(user, model, request);
        }
    }

    private AgentResponse converse(User user, ChatModel model, ChatRequest request) {
        UUID id = request.conversationId() == null ? UUID.randomUUID()
                : ConversationHistoryService.parse(request.conversationId());
        List<Message> turns = List.of();
        if (history != null && request.conversationId() != null) {
            // 404 for the conversation of another person, before any provider call.
            history.requireOwned(user, id);
            turns = history.recentContext(id);
        }
        String conversationId = history == null && request.conversationId() != null ? request.conversationId()
                : id.toString();
        AgentDeadline.start(deadline);
        AgentResponse response;
        try {
            response = answer(user, model, request, conversationId, turns);
        } finally {
            AgentDeadline.clear();
        }
        save(user, id, request, response);
        return response;
    }

    /** The answer is already computed, so a storage failure must not turn it into an error. */
    private void save(User user, UUID id, ChatRequest request, AgentResponse response) {
        if (history == null) {
            return;
        }
        try {
            history.record(user, id, request.message(), response);
        } catch (RuntimeException failure) {
            log.error("The conversation could not be saved: {}", failure.getClass().getName());
            log.debug("Conversation save failure", failure);
        }
    }

    private AgentResponse answer(User user, ChatModel model, ChatRequest request, String conversationId,
                                 List<Message> turns) {
        ResponseData data = new ResponseData();

        // The router never sees another role's agents, so it cannot choose them and the prompt stays short.
        List<AgentDefinition> allowed = agents.stream().filter(candidate -> candidate.isAllowedFor(user.getRole()))
                .toList();
        AgentDefinition agent = fromProvider(() -> routing.route(model, request.message(), allowed, turns).orElse(null));
        AgentDefinition conversation = allowed.stream()
                .filter(candidate -> candidate.name().equals(CONVERSATION_AGENT))
                .findFirst().orElse(null);
        if (agent != null && agent.name().equals(NAVIGATION_AGENT) && agent.isAllowedFor(user.getRole())) {
            String reply = fromProvider(() -> navigation.navigate(model, prompt(NAVIGATION_AGENT), request.message(),
                    turns, user.getRole(), data, new ModelCallLog("navigation", NAVIGATION_AGENT)));
            return data.toResponse(conversationId, NAVIGATION_AGENT, reply);
        }
        // It has no tools, so falling back to it can neither read platform data nor run anything.
        if (conversation != null && (agent == null || agent == conversation || !agent.isAllowedFor(user.getRole())
                || agent.tools().isEmpty())) {
            String system = conversationPrompt(agent == conversation ? null : agent, user);
            ChatResponse reply = fromProvider(() -> chatClients.getObject().build().prompt()
                    .advisors(new ModelCallLog("conversation", CONVERSATION_AGENT))
                    .system(system)
                    .messages(turns)
                    .user(request.message())
                    .call()
                    .chatResponse());
            return data.toResponse(conversationId, CONVERSATION_AGENT, text(reply));
        }
        if (agent == null) {
            return data.toResponse(conversationId, NONE, "No puedo ayudarte con eso. Puedo ayudarte con tus equipos "
                    + "y con la práctica de programación competitiva.");
        }
        if (!agent.isAllowedFor(user.getRole())) {
            return data.toResponse(conversationId, agent.name(), "Esa opción no está disponible para tu rol");
        }
        if (agent.tools().isEmpty()) {
            return data.toResponse(conversationId, agent.name(), "Esa función todavía no está disponible");
        }

        Map<String, Object> toolContext = new HashMap<>();
        toolContext.put(ResponseData.CONTEXT_KEY, data);
        if (request.teamId() != null) {
            toolContext.put(ResponseData.TEAM_ID_KEY, request.teamId());
        }
        String system = systemPrompt(agent, request.teamId() != null)
                + userContext.build(user, agent.name(), request.teamId()).map(facts -> "\n\n" + facts).orElse("");
        // The auto-configured builder applies the tool limits and error policy; ChatClient.create would skip them.
        ChatResponse answer = fromProvider(() -> {
            var prompt = chatClients.getObject().build().prompt()
                    .advisors(new ModelCallLog("agent", agent.name()))
                    .system(system)
                    .messages(turns)
                    .user(request.message())
                    .tools(agent.tools().toArray())
                    .toolContext(toolContext);
            if (!reasoningModel.isEmpty()) {
                var options = OpenAiChatOptions.builder().model(reasoningModel);
                if (!reasoningEffort.isEmpty()) {
                    options.reasoningEffort(reasoningEffort);
                }
                prompt.options(options);
            }
            return prompt.call().chatResponse();
        });
        return data.toResponse(conversationId, agent.name(), text(answer));
    }

    private static String text(ChatResponse response) {
        Generation result = response == null ? null : response.getResult();
        if (result == null) {
            return NO_ANSWER;
        }
        // When the tool limit is hit, the library answers with its own internal message.
        if (ToolCallLimitExceededException.FINISH_REASON.equals(result.getMetadata().getFinishReason())) {
            return "La consulta requirió demasiados pasos. Intenta con una pregunta más concreta.";
        }
        String text = result.getOutput().getText();
        return text == null || text.isBlank() ? NO_ANSWER : text.strip();
    }

    /** Provider details may contain request data or keys, so only the exception type reaches the log. */
    private static <T> T fromProvider(Supplier<T> call) {
        try {
            return call.get();
        } catch (AgentTimeoutException timeout) {
            throw timeout;
        } catch (RuntimeException exception) {
            log.error("The AI request failed: {}", exception.getClass().getName());
            log.debug("AI failure detail", exception);
            // A rule of the platform (for example a team that is not of the person) keeps its own message.
            for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
                if (cause instanceof ForbiddenException forbidden) {
                    throw forbidden;
                }
                // The 429 of the provider, after the client already retried, arrives as an SDK exception of this name.
                if (cause.getClass().getSimpleName().equals("RateLimitException")) {
                    throw new TooManyRequestsException(PROVIDER_BUSY);
                }
            }
            throw new ServiceUnavailableException("El asistente de IA no está disponible. Intenta más tarde");
        }
    }

    /** The conversational prompt stands alone: the shared rules are about answering from tools. */
    private static String conversationPrompt(AgentDefinition wanted, User user) {
        StringBuilder system = new StringBuilder(prompt(CONVERSATION_AGENT));
        // A role is not personal data, and it tells which platform functions make sense to mention.
        system.append("\n\nLa persona es ").append(user.getRole() == Role.COACH ? "coach." : "practicante.");
        if (wanted != null && INFO_AGENT.equals(wanted.name())) {
            system.append("\n\n").append(prompt("platform"));
        } else if (wanted != null) {
            system.append("\n\nLa función \"").append(wanted.description())
                    .append("\" todavía no está disponible para realizarse desde el chat. Dilo en una frase, no la "
                            + "simules y ayuda con orientación sobre el tema.");
        }
        return system.append("\n\n").append(language()).toString();
    }

    private static String language() {
        return "en".equals(LocaleContextHolder.getLocale().getLanguage())
                ? "Always answer in English." : "Responde siempre en español latinoamericano.";
    }

    private static String systemPrompt(AgentDefinition agent, boolean teamOpen) {
        // The model cannot see the tool context, so it is told whether a team is already selected.
        String team = teamOpen ? "Hay un equipo abierto en la aplicación; las tools lo usan automáticamente."
                : "No hay ningún equipo abierto en la aplicación.";
        return prompt("common") + "\n\n" + prompt(agent.name()) + "\n\n" + team + "\n" + language();
    }

    private static String prompt(String name) {
        try {
            return new ClassPathResource("prompts/" + name + ".md").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException("Missing prompt " + name, exception);
        }
    }
}
