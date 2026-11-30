package com.kodika.kodikalab.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kodika.kodikalab.support.Bearer;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The conversation history over HTTP with real security and PostgreSQL; only the model is replaced. Uses a temporary
 * schema in the test database.
 */
@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "AGENT_TEST_DB_URL", matches = ".+")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AgentHistoryIntegrationTests {
    private static final String SCHEMA = "agent_history_" + UUID.randomUUID().toString().replace("-", "");
    private static boolean schemaCreated;

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @MockitoBean ChatModel model;

    private final List<Prompt> prompts = new CopyOnWriteArrayList<>();
    private final AtomicInteger answers = new AtomicInteger();
    private String ana;
    private int anaId;
    private String ben;

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(System.getenv("AGENT_TEST_DB_URL"),
                System.getenv().getOrDefault("AGENT_TEST_DB_USER", "postgres"),
                System.getenv().getOrDefault("AGENT_TEST_DB_PASSWORD", ""));
    }

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws SQLException {
        try (Connection connection = connect(); var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + SCHEMA);
            schemaCreated = true;
        }
        registry.add("spring.datasource.url", () -> System.getenv("AGENT_TEST_DB_URL"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("AGENT_TEST_DB_USER", "postgres"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("AGENT_TEST_DB_PASSWORD", ""));
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create");
        registry.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
        registry.add("spring.datasource.hikari.connection-init-sql", () -> "SET search_path TO " + SCHEMA);
    }

    @AfterAll
    static void cleanUp() throws SQLException {
        if (schemaCreated) {
            try (Connection connection = connect(); var statement = connection.createStatement()) {
                statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
            }
        }
    }

    @BeforeEach
    void createUsersAndModel() throws Exception {
        String anaEmail = email();
        String benEmail = email();
        anaId = account(anaEmail);
        account(benEmail);
        ana = login(anaEmail);
        ben = login(benEmail);
        prompts.clear();
        answers.set(0);
        when(model.getOptions()).thenReturn(ToolCallingChatOptions.builder().build());
        // The router gets the JSON it expects; every other call is the conversation and answers with a counter.
        when(model.call(any(Prompt.class))).thenAnswer(invocation -> {
            Prompt prompt = invocation.getArgument(0);
            prompts.add(prompt);
            boolean router = prompt.getSystemMessage().getText().startsWith("You classify messages");
            return new ChatResponse(List.of(new Generation(new AssistantMessage(
                    router ? "{\"agent\":\"general\"}" : "Respuesta " + answers.incrementAndGet()))));
        });
    }

    @Test
    void aChatWithoutConversationIdStillAnswersAndNowReturnsOnePersisted() throws Exception {
        String id = chat(ana, "   ¿Qué es una   cola de prioridad?  ", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.agent").value("general"))
                .andExpect(jsonPath("$.message").value("Respuesta 1"))
                .andExpect(jsonPath("$.conversationId").isNotEmpty()).andReturn().getResponse().getContentAsString()
                .replaceAll(".*\"conversationId\":\"([^\"]+)\".*", "$1");

        assertThat(jdbc.queryForObject("SELECT titulo FROM conversacion_agente WHERE id = ?::uuid", String.class, id))
                .isEqualTo("¿Qué es una cola de prioridad?");
        assertThat(jdbc.queryForList("SELECT rol FROM mensaje_agente WHERE conversacion_id = ?::uuid ORDER BY id",
                String.class, id)).containsExactly("USER", "ASSISTANT");
    }

    @Test
    void theListAndTheDetailReturnTheExchangesInOrder() throws Exception {
        String id = conversationId(chat(ana, "Primera pregunta", null));
        chat(ana, "Segunda pregunta", id).andExpect(status().isOk())
                .andExpect(jsonPath("$.conversationId").value(id));

        mvc.perform(get("/api/agent/conversations").contextPath("/api").with(Bearer.of(ana)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].id").value(id))
                .andExpect(jsonPath("$.content[0].title").value("Primera pregunta"))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.page").value(0));
        mvc.perform(get("/api/agent/conversations/" + id).contextPath("/api").with(Bearer.of(ana)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages.length()").value(4))
                .andExpect(jsonPath("$.messages[0].role").value("USER"))
                .andExpect(jsonPath("$.messages[0].content").value("Primera pregunta"))
                .andExpect(jsonPath("$.messages[0].response").doesNotExist())
                .andExpect(jsonPath("$.messages[1].role").value("ASSISTANT"))
                .andExpect(jsonPath("$.messages[1].response.agent").value("general"))
                .andExpect(jsonPath("$.messages[1].response.message").value("Respuesta 1"))
                .andExpect(jsonPath("$.messages[2].content").value("Segunda pregunta"))
                .andExpect(jsonPath("$.messages[3].content").value("Respuesta 2"));
    }

    @Test
    void theListIsPagedAndPutsTheLatestConversationFirst() throws Exception {
        conversationId(chat(ana, "Uno", null));
        conversationId(chat(ana, "Dos", null));
        conversationId(chat(ana, "Tres", null));

        mvc.perform(get("/api/agent/conversations?page=0&size=2").contextPath("/api").with(Bearer.of(ana)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].title").value("Tres"))
                .andExpect(jsonPath("$.content[1].title").value("Dos"))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2));
        mvc.perform(get("/api/agent/conversations?page=1&size=2").contextPath("/api").with(Bearer.of(ana)))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].title").value("Uno"));
    }

    @Test
    void anotherPersonsConversationIsNotFoundAndNeverReachesTheModel() throws Exception {
        String id = conversationId(chat(ana, "Mi pregunta privada", null));
        int callsBefore = prompts.size();

        mvc.perform(get("/api/agent/conversations/" + id).contextPath("/api").with(Bearer.of(ben)))
                .andExpect(status().isNotFound());
        mvc.perform(patch("/api/agent/conversations/" + id).contextPath("/api").with(Bearer.of(ben))
                .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Mío\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/agent/conversations/" + id).contextPath("/api").with(Bearer.of(ben)))
                .andExpect(status().isNotFound());
        chat(ben, "Sigamos", id).andExpect(status().isNotFound());
        mvc.perform(get("/api/agent/conversations").contextPath("/api").with(Bearer.of(ben)))
                .andExpect(jsonPath("$.totalElements").value(0));

        assertThat(prompts).hasSize(callsBefore);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mensaje_agente WHERE conversacion_id = ?::uuid",
                Integer.class, id)).isEqualTo(2);
        mvc.perform(get("/api/agent/conversations/not-a-uuid").contextPath("/api").with(Bearer.of(ana)))
                .andExpect(status().isNotFound());
    }

    @Test
    void renamingAndDeletingWork() throws Exception {
        String id = conversationId(chat(ana, "Pregunta", null));

        mvc.perform(patch("/api/agent/conversations/" + id).contextPath("/api").with(Bearer.of(ana))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"  Grafos  \"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.title").value("Grafos"));
        mvc.perform(patch("/api/agent/conversations/" + id).contextPath("/api").with(Bearer.of(ana))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"   \"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.title").isNotEmpty());
        assertThat(jdbc.queryForObject("SELECT titulo FROM conversacion_agente WHERE id = ?::uuid", String.class, id))
                .isEqualTo("Grafos");

        mvc.perform(delete("/api/agent/conversations/" + id).contextPath("/api").with(Bearer.of(ana)))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/agent/conversations/" + id).contextPath("/api").with(Bearer.of(ana)))
                .andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mensaje_agente WHERE conversacion_id = ?::uuid",
                Integer.class, id)).isZero();
    }

    @Test
    void onlyTheLastTenTurnsAreSentToTheModelOldestFirst() throws Exception {
        String id = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO conversacion_agente(id, usuario_id, titulo, creado_en, actualizado_en)
                VALUES (?::uuid, ?, 'Larga', now(), now())
                """, id, anaId);
        for (int turn = 1; turn <= 12; turn++) {
            jdbc.update("INSERT INTO mensaje_agente(conversacion_id, rol, contenido, creado_en) "
                    + "VALUES (?::uuid, 'USER', ?, now())", id, "Pregunta " + turn);
            jdbc.update("INSERT INTO mensaje_agente(conversacion_id, rol, contenido, creado_en) "
                    + "VALUES (?::uuid, 'ASSISTANT', ?, now())", id, "Respuesta previa " + turn);
        }

        chat(ana, "Pregunta 13", id).andExpect(status().isOk());

        // Router and conversation: each gets the 10 previous turns and then the new question.
        assertThat(prompts).hasSize(2);
        for (Prompt prompt : prompts) {
            List<Message> sent = new ArrayList<>(prompt.getInstructions());
            sent.removeIf(message -> message.getMessageType() == MessageType.SYSTEM);
            assertThat(sent).hasSize(21);
            assertThat(sent.getFirst().getText()).isEqualTo("Pregunta 3");
            assertThat(sent.getFirst().getMessageType()).isEqualTo(MessageType.USER);
            assertThat(sent.get(1).getText()).isEqualTo("Respuesta previa 3");
            assertThat(sent.get(1).getMessageType()).isEqualTo(MessageType.ASSISTANT);
            assertThat(sent.getLast().getText()).isEqualTo("Pregunta 13");
            assertThat(sent).noneMatch(message -> "Pregunta 2".equals(message.getText()));
        }
    }

    private ResultActions chat(String token, String message, String conversationId) throws Exception {
        String body = "{\"message\":\"" + message + "\""
                + (conversationId == null ? "" : ",\"conversationId\":\"" + conversationId + "\"") + "}";
        return mvc.perform(post("/api/agent/chat").contextPath("/api").with(Bearer.of(token))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String conversationId(ResultActions chat) throws Exception {
        return chat.andExpect(status().isOk()).andReturn().getResponse().getContentAsString()
                .replaceAll(".*\"conversationId\":\"([^\"]+)\".*", "$1");
    }

    private String login(String email) throws Exception {
        var result = mvc.perform(post("/api/auth/login").contextPath("/api").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"Password123\"}"))
                .andExpect(status().isOk()).andReturn();
        return Bearer.tokenFrom(result.getResponse().getContentAsString());
    }

    private static String email() {
        return "test." + UUID.randomUUID().toString().replace("-", "") + "@gmail.com";
    }

    private int account(String email) {
        return jdbc.queryForObject("""
                INSERT INTO usuario(nombre_completo, correo, password_hash, rol, estado_cuenta)
                VALUES ('Usuario Prueba', ?, ?, 'PRACTICANTE', 'ACTIVO') RETURNING id
                """, Integer.class, email, encoder.encode("Password123"));
    }
}
