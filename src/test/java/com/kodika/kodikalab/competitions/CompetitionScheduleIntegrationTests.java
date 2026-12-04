package com.kodika.kodikalab.competitions;

import com.kodika.kodikalab.support.Bearer;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * El estado de la competencia sigue su horario al consultarla o usarla, contra PostgreSQL y por la API real. Opt-in:
 * requiere {@code ASSIGNMENT_TEST_DB_URL} apuntando a una base exclusiva de pruebas.
 */
@SpringBootTest
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "ASSIGNMENT_TEST_DB_URL", matches = ".+")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CompetitionScheduleIntegrationTests {
    private static final String SCHEMA = "schedule_test_" + UUID.randomUUID().toString().replace("-", "");
    private static boolean schemaCreated;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    String coachSession;
    String memberSession;
    int teamId;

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
        String hash = encoder.encode("Password123");
        String coach = account("COACH", hash);
        String member = account("PRACTICANTE", hash);
        teamId = jdbc.queryForObject("""
                INSERT INTO grupo_estudio(coach_id, nombre, nivel_esperado, codigo_invitacion)
                VALUES ((SELECT id FROM usuario WHERE correo = ?), 'Equipo Horario', 'Div3', ?) RETURNING id
                """, Integer.class, coach, UUID.randomUUID().toString().substring(0, 20));
        jdbc.update("""
                INSERT INTO practicante_grupo(grupo_id, practicante_id, estado)
                VALUES (?, (SELECT id FROM usuario WHERE correo = ?), 'ACTIVO')
                """, teamId, member);
        coachSession = login(coach);
        memberSession = login(member);
    }

    @Test
    void listingStartsAScheduledCompetitionFromItsStartTimeAndPersistsIt() throws Exception {
        int running = competition("PROGRAMADA", -60, 60);
        int future = competition("PROGRAMADA", 60, 120);

        listing(coachSession).andExpect(jsonPath("$.items[?(@.id == " + running + ")].status").value("EN_CURSO"))
                .andExpect(jsonPath("$.items[?(@.id == " + future + ")].status").value("PROGRAMADA"));

        assertThat(stored(running)).isEqualTo("EN_CURSO");
        assertThat(stored(future)).isEqualTo("PROGRAMADA");
    }

    @Test
    void theReadOnlyStandingsFinishACompetitionWhoseEndPassed() throws Exception {
        int running = competition("EN_CURSO", -120, -60);
        int neverStarted = competition("PROGRAMADA", -120, -60);

        standings(running, coachSession).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("FINALIZADA"));
        standings(neverStarted, memberSession).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FINALIZADA"));

        assertThat(stored(running)).isEqualTo("FINALIZADA");
        assertThat(stored(neverStarted)).isEqualTo("FINALIZADA");
    }

    @Test
    void theScheduleNeverMovesAStatusBackwards() throws Exception {
        int startedEarly = competition("EN_CURSO", 60, 120);
        int finishedEarly = competition("FINALIZADA", -60, 120);

        listing(coachSession).andExpect(status().isOk());

        assertThat(stored(startedEarly)).isEqualTo("EN_CURSO");
        assertThat(stored(finishedEarly)).isEqualTo("FINALIZADA");
    }

    @Test
    void manualResolutionsFollowTheSchedule() throws Exception {
        int running = assignment(competition("PROGRAMADA", -60, 60));
        int ended = assignment(competition("EN_CURSO", -120, -60));

        register(running).andExpect(status().isCreated());
        register(ended).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("La competencia ya finalizó: no se pueden registrar más resoluciones"));
    }

    @Test
    void theOfficialResultCanBeConfirmedOnceTheEndPassed() throws Exception {
        int ended = competition("PROGRAMADA", -120, -60);

        mvc.perform(post("/api/competitions/" + ended + "/official-result").contextPath("/api")
                        .with(Bearer.of(coachSession)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"finalPosition\":2,\"solvedProblems\":1,\"confirm\":true}"))
                .andExpect(status().isCreated());

        assertThat(stored(ended)).isEqualTo("FINALIZADA");
    }

    @Test
    void askingForTheStateTheScheduleAlreadyReachedSucceeds() throws Exception {
        int running = competition("PROGRAMADA", -60, 60);
        int ended = competition("EN_CURSO", -120, -60);

        change(running, "EN_CURSO").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("EN_CURSO"));
        change(ended, "FINALIZADA").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("FINALIZADA"));
        change(ended, "EN_CURSO").andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(
                "No se puede pasar la competencia de FINALIZADA a EN_CURSO: el estado solo avanza de PROGRAMADA a "
                        + "EN_CURSO y de EN_CURSO a FINALIZADA"));
    }

    @Test
    void theManualButtonsStillStartAndFinishEarlier() throws Exception {
        int future = competition("PROGRAMADA", 60, 120);

        change(future, "EN_CURSO").andExpect(status().isOk());
        change(future, "EN_CURSO").andExpect(status().isConflict());
        change(future, "FINALIZADA").andExpect(status().isOk());

        listing(coachSession).andExpect(jsonPath("$.items[?(@.id == " + future + ")].status").value("FINALIZADA"));
    }

    @Test
    void concurrentReadsAndAManualFinishNeitherFailNorGoBack() throws Exception {
        int running = competition("PROGRAMADA", -60, 60);
        List<Callable<Integer>> requests = new ArrayList<>();
        for (int index = 0; index < 8; index++) {
            requests.add(() -> standings(running, coachSession).andReturn().getResponse().getStatus());
        }
        requests.add(() -> change(running, "FINALIZADA").andReturn().getResponse().getStatus());

        try (var pool = Executors.newFixedThreadPool(requests.size())) {
            for (var result : pool.invokeAll(requests, 30, TimeUnit.SECONDS)) {
                assertThat(result.get()).isEqualTo(200);
            }
        }

        assertThat(stored(running)).isEqualTo("FINALIZADA");
    }

    private ResultActions listing(String session) throws Exception {
        return mvc.perform(get("/api/competitions?teamId=" + teamId).contextPath("/api").with(Bearer.of(session)));
    }

    private ResultActions standings(int competitionId, String session) throws Exception {
        return mvc.perform(get("/api/competitions/" + competitionId + "/standings").contextPath("/api")
                .with(Bearer.of(session)));
    }

    private ResultActions change(int competitionId, String target) throws Exception {
        return mvc.perform(patch("/api/competitions/" + competitionId + "/status").contextPath("/api")
                .with(Bearer.of(coachSession)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"" + target + "\"}"));
    }

    private ResultActions register(int competitionProblemId) throws Exception {
        return mvc.perform(post("/api/competitions/teams/" + teamId + "/problems/" + competitionProblemId
                        + "/resolutions").contextPath("/api").with(Bearer.of(memberSession))
                .contentType(MediaType.APPLICATION_JSON).content("{\"language\":\"Java\"}"));
    }

    /** Inicio y fin en minutos respecto de ahora. */
    private int competition(String state, int startMinutes, int endMinutes) {
        return jdbc.queryForObject("""
                INSERT INTO competencia(grupo_id, nombre_evento, fecha_inicio, fecha_fin, estado)
                VALUES (?, ?, CURRENT_TIMESTAMP + make_interval(mins => ?),
                        CURRENT_TIMESTAMP + make_interval(mins => ?), ?) RETURNING id
                """, Integer.class, teamId, "Horario " + UUID.randomUUID(), startMinutes, endMinutes, state);
    }

    private int assignment(int competitionId) {
        int problemId = jdbc.queryForObject("""
                INSERT INTO problema(titulo, url_problema, plataforma_origen)
                VALUES ('Problema Horario', 'https://example.com/problem', 'CSES') RETURNING id
                """, Integer.class);
        return jdbc.queryForObject("""
                INSERT INTO competencia_problema(competencia_id, problema_id, orden_letra)
                VALUES (?, ?, 'A') RETURNING id
                """, Integer.class, competitionId, problemId);
    }

    private String stored(int competitionId) {
        return jdbc.queryForObject("SELECT estado FROM competencia WHERE id = ?", String.class, competitionId);
    }

    private String account(String role, String hash) {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String email = "test." + suffix + "@gmail.com";
        int id = jdbc.queryForObject("""
                INSERT INTO usuario(nombre_completo, correo, password_hash, rol, estado_cuenta)
                VALUES ('Usuario Prueba', ?, ?, ?, 'ACTIVO') RETURNING id
                """, Integer.class, email, hash, role);
        if (role.equals("COACH")) {
            jdbc.update("INSERT INTO coach(usuario_id, especialidad_principal) VALUES (?, 'Grafos')", id);
        } else {
            jdbc.update("INSERT INTO practicante(usuario_id, codigo_estudiante, carrera) VALUES (?, ?, 'Ingeniería')",
                    id, suffix.substring(0, 20));
        }
        return email;
    }

    private String login(String email) throws Exception {
        var result = mvc.perform(post("/api/auth/login").contextPath("/api").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"Password123\"}"))
                .andExpect(status().isOk()).andReturn();
        return Bearer.tokenFrom(result.getResponse().getContentAsString());
    }
}
