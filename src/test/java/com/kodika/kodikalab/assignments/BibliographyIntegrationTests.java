package com.kodika.kodikalab.assignments;

import com.jayway.jsonpath.JsonPath;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import com.kodika.kodikalab.support.Bearer;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * US-20 por la API real contra PostgreSQL: bibliografía adicional de un problema asignado, quién puede verla y quién
 * puede cambiarla. Opt-in: requiere {@code ASSIGNMENT_TEST_DB_URL} apuntando a una base exclusiva de pruebas.
 */
@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "ASSIGNMENT_TEST_DB_URL", matches = ".+")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BibliographyIntegrationTests {
    private static final String SCHEMA = "bibliography_test_" + UUID.randomUUID().toString().replace("-", "");
    private static boolean schemaCreated;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    String passwordHash;
    Account coach;
    Account outsiderCoach;
    Account member;
    Account secondMember;
    Account retired;
    Account outsider;
    int teamId;
    String coachSession;
    String memberSession;

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(System.getenv("ASSIGNMENT_TEST_DB_URL"),
                System.getenv().getOrDefault("ASSIGNMENT_TEST_DB_USER", "postgres"),
                System.getenv().getOrDefault("ASSIGNMENT_TEST_DB_PASSWORD", ""));
    }

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws SQLException {
        try (Connection connection = connect(); var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + SCHEMA);
            schemaCreated = true;
        }
        registry.add("spring.datasource.url", () -> System.getenv("ASSIGNMENT_TEST_DB_URL"));
        registry.add("spring.datasource.username",
                () -> System.getenv().getOrDefault("ASSIGNMENT_TEST_DB_USER", "postgres"));
        registry.add("spring.datasource.password",
                () -> System.getenv().getOrDefault("ASSIGNMENT_TEST_DB_PASSWORD", ""));
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create");
        registry.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
        registry.add("spring.datasource.hikari.connection-init-sql", () -> "SET search_path TO " + SCHEMA);
        registry.add("spring.jpa.show-sql", () -> "false");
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
    void setUp() throws Exception {
        passwordHash = encoder.encode("Password123");
        coach = account("COACH");
        outsiderCoach = account("COACH");
        member = account("PRACTICANTE");
        secondMember = account("PRACTICANTE");
        retired = account("PRACTICANTE");
        outsider = account("PRACTICANTE");
        teamId = team(coach.id());
        membership(teamId, member.id(), "ACTIVO");
        membership(teamId, secondMember.id(), "ACTIVO");
        membership(teamId, retired.id(), "RETIRADO");
        coachSession = login(coach);
        memberSession = login(member);
    }

    private static final String BOOK = "{\"title\":\"  Libro de grafos \",\"url\":\" https://libros.example/grafos.pdf \"}";

    @Test
    void theOwningCoachAddsALinkThatMembersAndTheCoachSeeAndCanRemoveIt() throws Exception {
        int competitionId = contest("PUBLICO_GRUPO");
        int assignment = assignment(competitionId);

        String created = body(send(path(assignment), coachSession, BOOK).andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("Libro de grafos"))
                .andExpect(jsonPath("$.url").value("https://libros.example/grafos.pdf")));
        int entry = JsonPath.read(created, "$.id");

        read(path(assignment), memberSession).andExpect(status().isOk())
                .andExpect(jsonPath("$.entries[0].url").value("https://libros.example/grafos.pdf"))
                .andExpect(jsonPath("$.canEdit").value(false));
        read(path(assignment), coachSession).andExpect(jsonPath("$.canEdit").value(true));
        read("/api/competitions/" + competitionId + "/bibliography", memberSession).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].competitionProblemId").value(assignment))
                .andExpect(jsonPath("$.items[0].entries[0].title").value("Libro de grafos"));
        send(path(assignment), coachSession, BOOK).andExpect(status().isConflict())
                .andExpect(jsonPath("$.errors.url").exists());
        assertThat(count(assignment)).isEqualTo(1);

        remove(path(assignment) + "/" + entry, coachSession).andExpect(status().isNoContent());
        assertThat(count(assignment)).isZero();
        remove(path(assignment) + "/" + entry, coachSession).andExpect(status().isNotFound());
    }

    @Test
    void onlyWebLinksWithinTheLengthLimitsAreStored() throws Exception {
        int assignment = assignment(contest("PUBLICO_GRUPO"));
        for (String url : new String[] {"javascript:alert(1)", "data:text/html,x", "ftp://libros.example/a",
                "www.libros.example", "https:///sinhost", "https://libros.example/con espacio",
                "https://usuario:clave@libros.example/a", "https://libros.example/" + "a".repeat(500), "  "}) {
            send(path(assignment), coachSession, "{\"title\":\"Libro\",\"url\":\"" + url + "\"}")
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.url").exists());
        }
        for (String title : new String[] {"", "ab", "x".repeat(201)}) {
            send(path(assignment), coachSession,
                    "{\"title\":\"" + title + "\",\"url\":\"https://libros.example/a\"}")
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.title").exists());
        }
        send(path(assignment), coachSession,
                "{\"title\":\"Libro\",\"url\":\"https://libros.example/a\",\"documentId\":\"abc\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.documentId").exists());
        send(path(assignment), coachSession, "no es json").andExpect(status().isBadRequest());
        assertThat(count(assignment)).isZero();
    }

    @Test
    void onlyTheOwningCoachChangesItAndOnlyActiveMembersReadIt() throws Exception {
        int competitionId = contest("PUBLICO_GRUPO");
        int assignment = assignment(competitionId);
        int entry = JsonPath.read(body(send(path(assignment), coachSession, BOOK)), "$.id");

        for (Account denied : List.of(outsiderCoach, member)) {
            String session = login(denied);
            send(path(assignment), session, BOOK).andExpect(status().isForbidden());
            remove(path(assignment) + "/" + entry, session).andExpect(status().isForbidden());
        }
        for (Account denied : List.of(outsiderCoach, outsider, retired)) {
            String session = login(denied);
            read(path(assignment), session).andExpect(status().isForbidden());
            read("/api/competitions/" + competitionId + "/bibliography", session).andExpect(status().isForbidden());
        }
        mvc.perform(get(path(assignment)).contextPath("/api")).andExpect(status().isUnauthorized());
        read("/api/problems/bibliography/search?q=grafos", memberSession).andExpect(status().isForbidden());
        int other = assignment(contest("PUBLICO_GRUPO"));
        remove(path(other) + "/" + entry, coachSession).andExpect(status().isNotFound());
        read(path(Integer.MAX_VALUE), coachSession).andExpect(status().isNotFound());
        read("/api/competitions/" + Integer.MAX_VALUE + "/bibliography", coachSession)
                .andExpect(status().isNotFound());
        assertThat(count(assignment)).isEqualTo(1);
    }

    @Test
    void aLockedPrivateContestHidesItsBibliographyUntilTheKeyIsValidated() throws Exception {
        int competitionId = contest("PRIVADO_PASS");
        int assignment = assignment(competitionId);
        send(path(assignment), coachSession, BOOK).andExpect(status().isCreated());

        for (String url : List.of(path(assignment), "/api/competitions/" + competitionId + "/bibliography")) {
            read(url, memberSession).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("CONTEST_KEY_REQUIRED"))
                    .andExpect(content().string(not(containsString("libros.example"))));
        }
        send("/api/competitions/" + competitionId + "/access", memberSession, "{\"accessKey\":\"k-123\"}")
                .andExpect(status().isOk());
        read(path(assignment), memberSession).andExpect(status().isOk())
                .andExpect(jsonPath("$.entries[0].title").value("Libro de grafos"));
    }

    // ---- utilidades

    private static String path(int assignment) {
        return "/api/problems/assigned/" + assignment + "/bibliography";
    }

    private ResultActions read(String url, String session) throws Exception {
        return mvc.perform(get(url).contextPath("/api").with(Bearer.of(session)));
    }

    private ResultActions remove(String url, String session) throws Exception {
        return mvc.perform(delete(url).contextPath("/api").with(Bearer.of(session)));
    }

    private int contest(String accessType) throws Exception {
        String key = accessType.equals("PRIVADO_PASS") ? ",\"accessKey\":\"k-123\"" : "";
        return JsonPath.read(body(send("/api/competitions", coachSession, "{\"teamId\":" + teamId
                + ",\"eventName\":\"Reto " + UUID.randomUUID().toString().substring(0, 8) + "\",\"accessType\":\""
                + accessType + "\"" + key + ",\"startsAt\":\"2030-12-01T09:00:00-05:00\","
                + "\"endsAt\":\"2030-12-01T14:00:00-05:00\"}").andExpect(status().isCreated())), "$.id");
    }

    private int assignment(int competitionId) throws Exception {
        int problem = createProblem("Reto grafos", null, null);
        return JsonPath.read(body(assign(coachSession, competitionId, "[{\"problemId\":" + problem + "}]")
                .andExpect(status().isCreated())), "$.assigned[0].competitionProblemId");
    }

    private int count(int assignment) {
        return jdbc.queryForObject("SELECT count(*) FROM bibliografia_problema WHERE competencia_problema_id = ?",
                Integer.class, assignment);
    }

    private ResultActions changeStatus(String session, int competitionId, String state) throws Exception {
        return mvc.perform(patch("/api/competitions/" + competitionId + "/status").contextPath("/api")
                .with(Bearer.of(session)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"" + state + "\"}"));
    }

    private ResultActions send(String path, String session, String json) throws Exception {
        return mvc.perform(post(path).contextPath("/api").with(Bearer.of(session))
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions assign(String session, int competitionId, String problemsJson) throws Exception {
        return send("/api/problems/assign", session,
                "{\"competitionId\":" + competitionId + ",\"problems\":" + problemsJson + "}");
    }

    private int createProblem(String title, String sourceCode, String difficulty, String... topics) throws Exception {
        String suffix = UUID.randomUUID().toString();
        StringBuilder json = new StringBuilder("{\"title\":\"" + title + "\",\"url\":\"https://judge.example/p/" + suffix
                + "\"");
        if (sourceCode != null) {
            json.append(",\"sourceCode\":\"").append(sourceCode).append("\"");
        }
        if (difficulty != null) {
            json.append(",\"difficultyRating\":\"").append(difficulty).append("\"");
        }
        if (topics.length > 0) {
            List<String> quoted = new ArrayList<>();
            for (String topic : topics) {
                quoted.add("\"" + topic + "\"");
            }
            json.append(",\"topics\":[").append(String.join(",", quoted)).append("]");
        }
        json.append("}");
        return JsonPath.read(body(send("/api/problems", coachSession, json.toString())
                .andExpect(status().isCreated())), "$.id");
    }

    private static String body(ResultActions actions) throws Exception {
        return actions.andReturn().getResponse().getContentAsString();
    }

    private Account account(String role) {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String email = "test." + suffix + "@gmail.com";
        int id = jdbc.queryForObject("""
                INSERT INTO usuario(nombre_completo, correo, password_hash, rol, estado_cuenta)
                VALUES ('Usuario Prueba', ?, ?, ?, 'ACTIVO') RETURNING id
                """, Integer.class, email, passwordHash, role);
        if (role.equals("COACH")) {
            jdbc.update("INSERT INTO coach(usuario_id, especialidad_principal) VALUES (?, 'Grafos')", id);
        } else {
            jdbc.update("INSERT INTO practicante(usuario_id, codigo_estudiante, carrera) VALUES (?, ?, 'Ingeniería')",
                    id, suffix.substring(0, 20));
        }
        return new Account(id, email);
    }

    private int team(int coachId) {
        return jdbc.queryForObject("""
                INSERT INTO grupo_estudio(coach_id, nombre, nivel_esperado, codigo_invitacion)
                VALUES (?, 'Equipo Prueba', 'Div3', ?) RETURNING id
                """, Integer.class, coachId, UUID.randomUUID().toString().substring(0, 20));
    }

    private void membership(int groupId, int userId, String state) {
        jdbc.update("INSERT INTO practicante_grupo(grupo_id, practicante_id, estado) VALUES (?, ?, ?)", groupId, userId,
                state);
    }

    private String login(Account account) throws Exception {
        var result = mvc.perform(post("/api/auth/login").contextPath("/api").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + account.email() + "\",\"password\":\"Password123\"}"))
                .andExpect(status().isOk()).andReturn();
        String token = Bearer.tokenFrom(result.getResponse().getContentAsString());
        assertThat(token).isNotBlank();
        return token;
    }

    private record Account(int id, String email) {
    }
}
