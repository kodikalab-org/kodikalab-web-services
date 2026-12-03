package com.kodika.kodikalab.analytics;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import tools.jackson.databind.ObjectMapper;
import java.util.UUID;
import java.util.List;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "SUMMARY_TEST_DB_URL", matches = ".+")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TeamSummaryIntegrationTests {
    private static final String SCHEMA = "summary_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final String PASSWORD = "Password123";
    private static boolean schemaCreated;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired ObjectMapper mapper;
    String encodedPassword;
    Account coach;
    Account first;
    Account second;
    Account otherCoach;
    int teamId;
    int firstMembership;
    int secondMembership;
    int graphTopic;
    int treeTopic;

    private static Connection connect() throws SQLException {
        String url = System.getenv("SUMMARY_TEST_DB_URL");
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("Configure SUMMARY_TEST_DB_URL hacia una base exclusiva de pruebas");
        }
        return DriverManager.getConnection(url,
                System.getenv().getOrDefault("SUMMARY_TEST_DB_USER", "postgres"),
                System.getenv().getOrDefault("SUMMARY_TEST_DB_PASSWORD", ""));
    }

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws SQLException {
        try (Connection connection = connect(); var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + SCHEMA);
            schemaCreated = true;
        }
        registry.add("spring.datasource.url", () -> System.getenv("SUMMARY_TEST_DB_URL"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("SUMMARY_TEST_DB_USER", "postgres"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("SUMMARY_TEST_DB_PASSWORD", ""));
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
    void createTeamData() {
        encodedPassword = encoder.encode(PASSWORD);
        coach = account("COACH");
        otherCoach = account("COACH");
        first = account("PRACTICANTE");
        second = account("PRACTICANTE");
        teamId = team(coach.id());
        firstMembership = membership(teamId, first.id(), "ACTIVO");
        secondMembership = membership(teamId, second.id(), "ACTIVO");
        graphTopic = topic();
        treeTopic = topic();
    }

    @Test
    void teamWithoutFinishedContestsIsNoDataAndConcludesNothing() throws Exception {
        mvc.perform(get(path(teamId)).contextPath("/api").with(Bearer.of(login(coach))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NO_DATA"))
                .andExpect(jsonPath("$.teamName").value("Equipo Prueba"))
                .andExpect(jsonPath("$.strengths").isEmpty())
                .andExpect(jsonPath("$.toReinforce").isEmpty())
                .andExpect(jsonPath("$.confirmed").isEmpty())
                .andExpect(jsonPath("$.unavailable[0]").value("Problemas asignados en competencias finalizadas"))
                .andExpect(jsonPath("$.metrics.activeMembers").value(2));
    }

    @Test
    void oneFinishedContestIsLimitedActivityWithTheConfirmedSplit() throws Exception {
        int[] cps = contest("Concurso 1", graphTopic, 3);
        resolution(firstMembership, cps[0], "ACCEPTED");
        resolution(firstMembership, cps[1], "ACCEPTED");
        resolution(secondMembership, cps[2], "WRONG_ANSWER");

        mvc.perform(get(path(teamId)).contextPath("/api").with(Bearer.of(login(coach))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("LIMITED_ACTIVITY"))
                .andExpect(jsonPath("$.metrics.assignedProblems").value(3))
                .andExpect(jsonPath("$.metrics.solvedProblems").value(2))
                .andExpect(jsonPath("$.metrics.contestsFinished").value(1))
                .andExpect(jsonPath("$.metrics.lastContest.name").value("Concurso 1"))
                .andExpect(jsonPath("$.needsEvidence").isNotEmpty())
                .andExpect(jsonPath("$.confirmed").isNotEmpty())
                .andExpect(jsonPath("$.period.from").exists());
    }

    @Test
    void enoughActivityIsOkWithStrengthsAndTopicsToReinforce() throws Exception {
        int[] graphs = contest("Concurso 1", graphTopic, 3);
        int[] trees = contest("Concurso 2", treeTopic, 3);
        for (int cp : graphs) {
            resolution(firstMembership, cp, "ACCEPTED");
        }
        for (int cp : trees) {
            resolution(secondMembership, cp, "WRONG_ANSWER");
        }

        mvc.perform(get(path(teamId)).contextPath("/api").with(Bearer.of(login(coach))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OK"))
                .andExpect(jsonPath("$.metrics.assignedProblems").value(6))
                .andExpect(jsonPath("$.metrics.solvedProblems").value(3))
                .andExpect(jsonPath("$.metrics.completionRate").value(50.0))
                .andExpect(jsonPath("$.metrics.contestsFinished").value(2))
                .andExpect(jsonPath("$.metrics.lastContest.name").value("Concurso 2"))
                .andExpect(jsonPath("$.strengths.length()").value(1))
                .andExpect(jsonPath("$.strengths[0].evidence").isNotEmpty())
                .andExpect(jsonPath("$.toReinforce.length()").value(1))
                .andExpect(jsonPath("$.needsEvidence").isEmpty())
                .andExpect(jsonPath("$.unavailable").isNotEmpty());
    }

    @Test
    void readingTheSummaryWritesNothing() throws Exception {
        int[] cps = contest("Concurso 1", graphTopic, 3);
        resolution(firstMembership, cps[0], "ACCEPTED");
        String before = counts();

        mvc.perform(get(path(teamId)).contextPath("/api").with(Bearer.of(login(coach)))).andExpect(status().isOk());

        assertThat(counts()).isEqualTo(before);
    }

    @Test
    void onlyTheOwningCoachCanReadIt() throws Exception {
        mvc.perform(get(path(teamId)).contextPath("/api").with(Bearer.of(login(otherCoach))))
                .andExpect(status().isForbidden());
        mvc.perform(get(path(teamId)).contextPath("/api").with(Bearer.of(login(first))))
                .andExpect(status().isForbidden());
        mvc.perform(get(path(teamId)).contextPath("/api")).andExpect(status().isUnauthorized());
    }

    @Test
    void unknownTeamIsNotFound() throws Exception {
        mvc.perform(get(path(teamId + 100000)).contextPath("/api").with(Bearer.of(login(coach))))
                .andExpect(status().isNotFound());
    }

    private String counts() {
        return jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM competencia) || '/' || (SELECT count(*) FROM competencia_problema)
                    || '/' || (SELECT count(*) FROM resolucion_problema) || '/' || (SELECT count(*) FROM usuario)
                    || '/' || (SELECT count(*) FROM practicante_grupo)
                """, String.class);
    }

    private int topic() {
        return jdbc.queryForObject("INSERT INTO tema(nombre) VALUES (?) RETURNING id", Integer.class,
                "Tema Prueba " + UUID.randomUUID());
    }

    /** Competencia FINALIZADA con {@code count} problemas nuevos del tema; devuelve los ids de competencia_problema. */
    private int[] contest(String name, int topicId, int count) {
        int competition = jdbc.queryForObject("""
                INSERT INTO competencia(grupo_id, nombre_evento, fecha_inicio, fecha_fin, estado)
                VALUES (?, ?, CURRENT_TIMESTAMP - INTERVAL '6 hours', CURRENT_TIMESTAMP - INTERVAL '1 hour',
                    'FINALIZADA') RETURNING id
                """, Integer.class, teamId, name);
        int[] result = new int[count];
        for (int i = 0; i < count; i++) {
            int problem = problem();
            jdbc.update("INSERT INTO problema_tema(problema_id, tema_id) VALUES (?, ?)", problem, topicId);
            result[i] = jdbc.queryForObject("""
                    INSERT INTO competencia_problema(competencia_id, problema_id, orden_letra)
                    VALUES (?, ?, ?) RETURNING id
                    """, Integer.class, competition, problem, String.valueOf((char) ('A' + i)));
        }
        return result;
    }

    private Account account(String role) {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String email = "test." + suffix + "@gmail.com";
        int id = jdbc.queryForObject("""
                INSERT INTO usuario(nombre_completo, correo, password_hash, rol, estado_cuenta)
                VALUES ('Usuario Prueba', ?, ?, ?, 'ACTIVO') RETURNING id
                """, Integer.class, email, encodedPassword, role);
        if ("COACH".equals(role)) {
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

    private int membership(int groupId, int userId, String status) {
        return jdbc.queryForObject("""
                INSERT INTO practicante_grupo(grupo_id, practicante_id, estado)
                VALUES (?, ?, ?) RETURNING id
                """, Integer.class, groupId, userId, status);
    }

    private int problem() {
        return jdbc.queryForObject("""
                INSERT INTO problema(titulo, url_problema)
                VALUES ('Problema Prueba', 'https://example.com/problem') RETURNING id
                """, Integer.class);
    }

    private void resolution(int membershipId, int assignedProblemId, String verdict) {
        jdbc.update("""
                INSERT INTO resolucion_problema(practicante_grupo_id, competencia_problema_id, veredicto)
                VALUES (?, ?, ?)
                """, membershipId, assignedProblemId, verdict);
    }

    private String login(Account account) throws Exception {
        var result = mvc.perform(post("/api/auth/login").contextPath("/api")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + account.email() + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn();
        String token = Bearer.tokenFrom(result.getResponse().getContentAsString());
        assertThat(token).isNotBlank();
        return token;
    }

    private String path(int id) {
        return "/api/analytics/teams/" + id + "/summary";
    }

    private record Account(int id, String email) {
    }
}
