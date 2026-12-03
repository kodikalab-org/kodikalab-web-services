package com.kodika.kodikalab.teams;

import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserRepository;
import com.kodika.kodikalab.users.UserStatus;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.kodika.kodikalab.teams.studygroup.GroupStatus;
import com.kodika.kodikalab.teams.studygroup.StudyGroupRepository;
import java.util.ArrayList;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** Ingreso concurrente a un grupo: el cupo y el estado se revalidan con la fila del grupo bloqueada. */
@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIfEnvironmentVariable(named = "PROFILE_TEST_DB_URL", matches = ".+")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GroupJoinConcurrencyIntegrationTests {

    private static final String SCHEMA = "groupjoinrace_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final String PASSWORD = "Password123";
    private static boolean schemaCreated;

    @Autowired TestRestTemplate http;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired JdbcTemplate jdbc;
    @Autowired StudyGroupRepository groups;
    @Autowired PlatformTransactionManager transactionManager;

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(
                System.getenv("PROFILE_TEST_DB_URL"),
                System.getenv().getOrDefault("PROFILE_TEST_DB_USER", "postgres"),
                System.getenv().getOrDefault("PROFILE_TEST_DB_PASSWORD", ""));
    }

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws SQLException {
        try (Connection connection = connect(); var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + SCHEMA);
            schemaCreated = true;
        }
        registry.add("spring.datasource.url", () -> System.getenv("PROFILE_TEST_DB_URL"));
        registry.add("spring.datasource.username",
                () -> System.getenv().getOrDefault("PROFILE_TEST_DB_USER", "postgres"));
        registry.add("spring.datasource.password",
                () -> System.getenv().getOrDefault("PROFILE_TEST_DB_PASSWORD", ""));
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

    private static final int ATTEMPTS = 5;
    private static final long TIMEOUT_SECONDS = 60;

    @Test
    void concurrentJoinsToAGroupWithOneFreeSeatAdmitExactlyOne() throws Exception {
        String coach = coachSession();
        Integer groupId = createGroup(coach, "Carrera cupo", "PUBLICO", 1);
        List<String> sessions = new ArrayList<>();
        for (int i = 0; i < ATTEMPTS; i++) {
            sessions.add(practitionerSession());
        }

        List<ResponseEntity<Map<String, Object>>> responses = runTogether(sessions.stream()
                .<Callable<ResponseEntity<Map<String, Object>>>>map(
                        session -> () -> post("/teams/" + groupId + "/join", session))
                .toList());

        assertThat(responses.stream().filter(r -> r.getStatusCode().value() == 201)).hasSize(1);
        var rejected = responses.stream().filter(r -> r.getStatusCode().value() != 201).toList();
        assertThat(rejected).hasSize(ATTEMPTS - 1);
        assertThat(rejected).allSatisfy(r -> {
            assertThat(r.getStatusCode().value()).isEqualTo(409);
            assertThat(r.getBody()).containsEntry("code", "GROUP_FULL");
        });
        assertThat(activeMembers(groupId)).isEqualTo(1);
    }

    @Test
    void concurrentAcceptancesNeverExceedTheCapacity() throws Exception {
        String coach = coachSession();
        Integer groupId = createGroup(coach, "Carrera aceptar", "PROTEGIDO", 1);
        List<Object> membershipIds = new ArrayList<>();
        for (int i = 0; i < ATTEMPTS; i++) {
            membershipIds.add(join(practitionerSession(), groupId).get("membershipId"));
        }

        List<ResponseEntity<Map<String, Object>>> responses = runTogether(membershipIds.stream()
                .<Callable<ResponseEntity<Map<String, Object>>>>map(
                        id -> () -> exchange("/teams/" + groupId + "/memberships/" + id, HttpMethod.PATCH,
                                Map.of("decision", "ACEPTAR"), coach))
                .toList());

        assertThat(responses.stream().filter(r -> r.getStatusCode().value() == 200)).hasSize(1);
        assertThat(responses.stream().filter(r -> r.getStatusCode().value() != 200)).allSatisfy(r -> {
            assertThat(r.getStatusCode().value()).isEqualTo(409);
            assertThat(r.getBody()).containsEntry("code", "GROUP_FULL");
        });
        assertThat(activeMembers(groupId)).isEqualTo(1);
    }

    /**
     * Determinista: una transaccion mantiene bloqueada la fila del grupo (como un archivado en curso);
     * el ingreso ya leyo el grupo ACTIVO y queda esperando el bloqueo; recien entonces el archivado
     * se confirma. El ingreso no puede terminar ACTIVO dentro de un grupo ARCHIVADO.
     */
    @Test
    void aJoinThatWaitsForTheLockWhileTheGroupIsArchivedIsRejected() throws Exception {
        String coach = coachSession();
        Integer groupId = createGroup(coach, "Carrera archivo", "PUBLICO", 5);
        String practitioner = practitionerSession();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> archiver = pool.submit(() -> tx.executeWithoutResult(status -> {
                var group = groups.findForUpdate(groupId).orElseThrow();
                locked.countDown();
                await(release);
                group.setStatus(GroupStatus.ARCHIVADO);
                groups.saveAndFlush(group);
            }));
            assertThat(locked.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

            Future<ResponseEntity<Map<String, Object>>> join = pool.submit(
                    () -> post("/teams/" + groupId + "/join", practitioner));
            waitUntilSomeoneWaitsForALock();
            release.countDown();
            archiver.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

            var response = join.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            assertThat(response.getStatusCode().value()).isEqualTo(409);
            assertThat(response.getBody()).containsEntry("code", "GROUP_NOT_JOINABLE");
            assertThat(activeMembers(groupId)).isZero();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    private List<ResponseEntity<Map<String, Object>>> runTogether(
            List<Callable<ResponseEntity<Map<String, Object>>>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<ResponseEntity<Map<String, Object>>>> futures = new ArrayList<>();
            for (var task : tasks) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return task.call();
                }));
            }
            assertThat(ready.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<ResponseEntity<Map<String, Object>>> results = new ArrayList<>();
            for (var future : futures) {
                results.add(future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private void waitUntilSomeoneWaitsForALock() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (System.nanoTime() < deadline) {
            Integer waiting = jdbc.queryForObject(
                    "select count(*) from pg_stat_activity where wait_event_type = 'Lock' "
                            + "and datname = current_database() and query ilike '%for%update%'",
                    Integer.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("el ingreso nunca quedo esperando el bloqueo del grupo");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("timeout esperando la liberacion del bloqueo");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private int activeMembers(Integer groupId) {
        return jdbc.queryForObject(
                "select count(*) from practicante_grupo where grupo_id = ? and estado = 'ACTIVO'",
                Integer.class, groupId);
    }

    // ---- helpers

    private ResponseEntity<List<Map<String, Object>>> list(String path, String session) {
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(session)),
                new ParameterizedTypeReference<List<Map<String, Object>>>() {});
    }

    private int statusOf(String path, String session) {
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(session)), Object.class)
                .getStatusCode().value();
    }

    private ResponseEntity<Map<String, Object>> post(String path, String session) {
        return http.exchange(path, HttpMethod.POST, new HttpEntity<>(headers(session)),
                new ParameterizedTypeReference<Map<String, Object>>() {});
    }

    private ResponseEntity<Map<String, Object>> exchange(String path, HttpMethod method, Object body,
                                                          String session) {
        return http.exchange(path, method, new HttpEntity<>(body, headers(session)),
                new ParameterizedTypeReference<Map<String, Object>>() {});
    }

    private List<Map<String, Object>> myTeams(String session) {
        return list("/teams/me", session).getBody();
    }

    private Integer createGroup(String coach, String name, String visibility, int capacity) {
        var created = exchange("/teams", HttpMethod.POST, Map.of("name", name, "expectedLevel", "Div3",
                "maxCapacity", capacity, "visibility", visibility), coach);
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        return (Integer) created.getBody().get("groupId");
    }

    private Map<String, Object> join(String session, Integer groupId) {
        var joined = post("/teams/" + groupId + "/join", session);
        assertThat(joined.getStatusCode().value()).isEqualTo(201);
        return joined.getBody();
    }

    private User account(Role role) {
        User user = new User();
        user.setFullName("Usuario de Prueba");
        user.setEmail("test.hub." + UUID.randomUUID() + "@gmail.com");
        user.setPasswordHash(encoder.encode(PASSWORD));
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVO);
        user.setCreatedAt(OffsetDateTime.now());
        return users.saveAndFlush(user);
    }

    private String login(User user) {
        var response = exchange("/auth/login", HttpMethod.POST,
                Map.of("email", user.getEmail(), "password", PASSWORD), null);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return (String) response.getBody().get("token");
    }

    private String coachSession() {
        String session = login(account(Role.COACH));
        var profile = exchange("/users/me", HttpMethod.PUT,
                Map.of("especialidadPrincipal", "Grafos", "aniosExperiencia", 4), session);
        assertThat(profile.getStatusCode().value()).isEqualTo(200);
        return session;
    }

    private String practitionerSession() {
        return practitionerSession(account(Role.PRACTICANTE));
    }

    private String practitionerSession(User user) {
        String session = login(user);
        var profile = exchange("/users/me", HttpMethod.PUT,
                Map.of("codigoEstudiante", "T" + UUID.randomUUID().toString().substring(0, 8),
                        "carrera", "Ingenieria de Software", "cicloAcademico", 5,
                        "nivelCompetitivo", "INTERMEDIO"), session);
        assertThat(profile.getStatusCode().value()).isEqualTo(200);
        return session;
    }

    private HttpHeaders headers(String session) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (session != null) {
            headers.setBearerAuth(session);
        }
        return headers;
    }
}
