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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** Hub de grupo: integrantes con ranking, códigos de error estables, salir, archivar y editar un grupo publicado. */
@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIfEnvironmentVariable(named = "PROFILE_TEST_DB_URL", matches = ".+")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GroupHubIntegrationTests {

    private static final String SCHEMA = "grouphub_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final String PASSWORD = "Password123";
    private static boolean schemaCreated;

    @Autowired TestRestTemplate http;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder encoder;
    @Autowired JdbcTemplate jdbc;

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

    // ---- GET /teams/{id}/members

    @Test
    void coachAndActiveMembersSeeTheMembersWithRankingAndNoPersonalData() {
        String coach = coachSession();
        Integer groupId = createGroup(coach, "Hub integrantes", "PUBLICO", 5);
        String member = practitionerSession();
        join(member, groupId);
        join(practitionerSession(), groupId);
        // una solicitud pendiente en un grupo protegido no aparece entre los integrantes
        Integer protectedGroup = createGroup(coach, "Hub protegido", "PROTEGIDO", 5);
        join(practitionerSession(), protectedGroup);

        for (String session : List.of(coach, member)) {
            var response = list("/teams/" + groupId + "/members", session);
            assertThat(response.getStatusCode().value()).isEqualTo(200);
            assertThat(response.getBody()).hasSize(2);
            Map<String, Object> first = response.getBody().get(0);
            assertThat(first).containsKeys("userId", "fullName", "codeforcesHandle", "acceptedProblems",
                    "position", "joinedAt");
            assertThat(first).doesNotContainKeys("email", "studentCode", "career", "academicCycle");
            assertThat(first.get("acceptedProblems")).isEqualTo(0);
            assertThat(first.get("position")).isEqualTo(1);
        }

        assertThat(list("/teams/" + protectedGroup + "/members", coach).getBody()).isEmpty();
    }

    @Test
    void outsidersAndOtherCoachesCannotSeeTheMembers() {
        String coach = coachSession();
        Integer groupId = createGroup(coach, "Hub privado", "PUBLICO", 5);

        assertThat(statusOf("/teams/" + groupId + "/members", practitionerSession()))
                .isEqualTo(403);
        assertThat(statusOf("/teams/" + groupId + "/members", coachSession()))
                .isEqualTo(403);
        assertThat(statusOf("/teams/999999/members", coach)).isEqualTo(404);
    }

    // ---- activeMembers

    @Test
    void theExploreListShowsTheActiveMemberCount() {
        String coach = coachSession();
        Integer groupId = createGroup(coach, "Hub conteo", "PUBLICO", 5);
        String member = practitionerSession();
        join(member, groupId);

        Map<String, Object> group = list("/teams", member).getBody().stream()
                .filter(item -> groupId.equals(item.get("groupId"))).findFirst().orElseThrow();

        assertThat(group.get("activeMembers")).isEqualTo(1);
        assertThat(group.get("maxCapacity")).isEqualTo(5);
    }

    // ---- códigos de error estables

    @Test
    void joinFailuresCarryAStableCodeAndKeepTheirMessage() {
        String coach = coachSession();
        Integer full = createGroup(coach, "Hub lleno", "PUBLICO", 1);
        String first = practitionerSession();
        join(first, full);

        var again = post("/teams/" + full + "/join", first);
        assertThat(again.getStatusCode().value()).isEqualTo(409);
        assertThat(again.getBody()).containsEntry("message", "Ya perteneces a este grupo")
                .containsEntry("code", "ALREADY_MEMBER");

        var denied = post("/teams/" + full + "/join", practitionerSession());
        assertThat(denied.getStatusCode().value()).isEqualTo(409);
        assertThat(denied.getBody()).containsEntry("message", "El grupo alcanzo su capacidad maxima")
                .containsEntry("code", "GROUP_FULL");

        Integer protectedGroup = createGroup(coach, "Hub pendiente", "PROTEGIDO", 5);
        String applicant = practitionerSession();
        join(applicant, protectedGroup);
        var pending = post("/teams/" + protectedGroup + "/join", applicant);
        assertThat(pending.getStatusCode().value()).isEqualTo(409);
        assertThat(pending.getBody()).containsEntry("code", "REQUEST_PENDING");
    }

    @Test
    void expelledMemberAndUnavailableGroupsHaveTheirOwnCodes() {
        String coach = coachSession();
        Integer groupId = createGroup(coach, "Hub expulsion", "PUBLICO", 5);
        String member = practitionerSession();
        Integer membershipId = (Integer) join(member, groupId).get("membershipId");
        var expelled = exchange("/teams/" + groupId + "/memberships/" + membershipId, HttpMethod.PATCH,
                Map.of("decision", "EXPULSAR"), coach);
        assertThat(expelled.getStatusCode().value()).isEqualTo(200);

        var denied = post("/teams/" + groupId + "/join", member);
        assertThat(denied.getStatusCode().value()).isEqualTo(403);
        assertThat(denied.getBody()).containsEntry("code", "MEMBER_EXPELLED");

        var draft = exchange("/teams", HttpMethod.POST, Map.of("name", "Hub borrador", "draft", true), coach);
        Integer draftId = (Integer) draft.getBody().get("groupId");
        var notPublished = post("/teams/" + draftId + "/join", practitionerSession());
        assertThat(notPublished.getStatusCode().value()).isEqualTo(409);
        assertThat(notPublished.getBody()).containsEntry("code", "GROUP_NOT_JOINABLE");
    }

    // ---- salir del grupo

    @Test
    void activeMemberLeavesAndFreesTheCapacity() {
        String coach = coachSession();
        Integer groupId = createGroup(coach, "Hub salir", "PUBLICO", 1);
        String member = practitionerSession();
        join(member, groupId);

        var left = post("/teams/" + groupId + "/leave", member);

        assertThat(left.getStatusCode().value()).isEqualTo(200);
        assertThat(left.getBody()).containsEntry("status", "RETIRADO").containsEntry("groupId", groupId);
        Map<?, ?> membership = (Map<?, ?>) myTeams(member).get(0).get("membership");
        assertThat(membership.get("status")).isEqualTo("RETIRADO");
        assertThat(statusOf("/teams/" + groupId + "/members", member)).isEqualTo(403);
        assertThat(list("/teams/" + groupId + "/members", coach).getBody()).isEmpty();

        var another = post("/teams/" + groupId + "/join", practitionerSession());
        assertThat(another.getStatusCode().value()).isEqualTo(201);

        var twice = post("/teams/" + groupId + "/leave", member);
        assertThat(twice.getStatusCode().value()).isEqualTo(409);
        assertThat(twice.getBody()).containsEntry("code", "NOT_ACTIVE_MEMBER");
    }

    @Test
    void coachesAndNonMembersCannotLeave() {
        String coach = coachSession();
        Integer groupId = createGroup(coach, "Hub salir ajeno", "PUBLICO", 5);

        assertThat(post("/teams/" + groupId + "/leave", coach).getStatusCode().value()).isEqualTo(403);
        assertThat(post("/teams/" + groupId + "/leave", practitionerSession()).getStatusCode().value())
                .isEqualTo(404);
    }

    // ---- archivar

    @Test
    void coachArchivesAPublishedGroupAndItLeavesTheExploreList() {
        String coach = coachSession();
        Integer groupId = createGroup(coach, "Hub archivo", "PUBLICO", 5);
        String member = practitionerSession();

        var archived = post("/teams/" + groupId + "/archive", coach);

        assertThat(archived.getStatusCode().value()).isEqualTo(200);
        assertThat(archived.getBody()).containsEntry("status", "ARCHIVADO").containsEntry("groupId", groupId);
        assertThat(list("/teams", member).getBody()).noneMatch(item -> groupId.equals(item.get("groupId")));
        var join = post("/teams/" + groupId + "/join", member);
        assertThat(join.getStatusCode().value()).isEqualTo(409);
        assertThat(join.getBody()).containsEntry("message", "No se puede ingresar a un grupo archivado")
                .containsEntry("code", "GROUP_NOT_JOINABLE");
        assertThat(post("/teams/" + groupId + "/archive", coach).getStatusCode().value()).isEqualTo(409);
    }

    @Test
    void onlyTheOwningCoachCanArchiveAndDraftsCannotBeArchived() {
        String coach = coachSession();
        Integer groupId = createGroup(coach, "Hub archivo ajeno", "PUBLICO", 5);
        var draft = exchange("/teams", HttpMethod.POST, Map.of("name", "Hub borrador 2", "draft", true), coach);
        Integer draftId = (Integer) draft.getBody().get("groupId");

        assertThat(post("/teams/" + groupId + "/archive", coachSession()).getStatusCode().value()).isEqualTo(403);
        assertThat(post("/teams/" + groupId + "/archive", practitionerSession()).getStatusCode().value())
                .isEqualTo(403);
        assertThat(post("/teams/" + draftId + "/archive", coach).getStatusCode().value()).isEqualTo(409);
    }

    // ---- editar un grupo publicado

    @Test
    void coachEditsAPublishedGroupButNotBelowItsActiveMembers() {
        String coach = coachSession();
        Integer groupId = createGroup(coach, "Hub editar", "PUBLICO", 5);
        join(practitionerSession(), groupId);
        join(practitionerSession(), groupId);

        var edited = exchange("/teams/" + groupId, HttpMethod.PATCH, Map.of(
                "name", "Hub editado", "description", "Nueva", "expectedLevel", "Div2",
                "sessionSchedule", "Lunes 7pm", "maxCapacity", 3), coach);

        assertThat(edited.getStatusCode().value()).isEqualTo(200);
        assertThat(edited.getBody()).containsEntry("name", "Hub editado").containsEntry("description", "Nueva")
                .containsEntry("expectedLevel", "Div2").containsEntry("sessionSchedule", "Lunes 7pm")
                .containsEntry("maxCapacity", 3).containsEntry("status", "ACTIVO")
                .containsEntry("activeMembers", 2);

        var tooSmall = exchange("/teams/" + groupId, HttpMethod.PATCH, Map.of("maxCapacity", 1), coach);
        assertThat(tooSmall.getStatusCode().value()).isEqualTo(409);
        assertThat(tooSmall.getBody()).containsEntry("code", "CAPACITY_BELOW_MEMBERS");

        var blankName = exchange("/teams/" + groupId, HttpMethod.PATCH, Map.of("name", "  "), coach);
        assertThat(blankName.getStatusCode().value()).isEqualTo(400);

        var persisted = list("/teams/me", coach).getBody().stream()
                .filter(item -> groupId.equals(item.get("groupId"))).findFirst().orElseThrow();
        assertThat(persisted).containsEntry("name", "Hub editado").containsEntry("maxCapacity", 3);
    }

    @Test
    void editingRequiresTheOwningCoachAndAPublishedGroup() {
        String coach = coachSession();
        Integer groupId = createGroup(coach, "Hub editar ajeno", "PUBLICO", 5);
        var draft = exchange("/teams", HttpMethod.POST, Map.of("name", "Hub borrador 3", "draft", true), coach);
        Integer draftId = (Integer) draft.getBody().get("groupId");
        Integer archivedId = createGroup(coach, "Hub editar archivado", "PUBLICO", 5);
        post("/teams/" + archivedId + "/archive", coach);

        assertThat(exchange("/teams/" + groupId, HttpMethod.PATCH, Map.of("name", "X"), coachSession())
                .getStatusCode().value()).isEqualTo(403);
        assertThat(exchange("/teams/" + groupId, HttpMethod.PATCH, Map.of("name", "X"), practitionerSession())
                .getStatusCode().value()).isEqualTo(403);
        assertThat(exchange("/teams/" + draftId, HttpMethod.PATCH, Map.of("name", "X"), coach)
                .getStatusCode().value()).isEqualTo(409);
        assertThat(exchange("/teams/" + archivedId, HttpMethod.PATCH, Map.of("name", "X"), coach)
                .getStatusCode().value()).isEqualTo(409);
    }

    @Test
    void membersEndpointHidesWhatOthersSolvedDuringTheFreezeButNotTheViewersOwnOrTheCoachs() {
        String coach = coachSession();
        Integer groupId = createGroup(coach, "Hub congelado", "PUBLICO", 5);
        User owner = account(Role.PRACTICANTE);
        String ownerSession = practitionerSession(owner);
        User other = account(Role.PRACTICANTE);
        String otherSession = practitionerSession(other);
        join(ownerSession, groupId);
        join(otherSession, groupId);
        Integer ownerMembership = jdbc.queryForObject(
                "SELECT id FROM practicante_grupo WHERE grupo_id = ? AND practicante_id = ?", Integer.class,
                groupId, owner.getId());
        Integer problem = jdbc.queryForObject("""
                INSERT INTO problema(titulo, url_problema, limite_tiempo_ms, limite_memoria_mb, plataforma_origen)
                VALUES ('Congelado hub', ?, 1000, 256, 'CODEFORCES') RETURNING id
                """, Integer.class, "https://judge.example/p/" + UUID.randomUUID());
        Integer competition = jdbc.queryForObject("""
                INSERT INTO competencia(grupo_id, nombre_evento, fecha_inicio, fecha_fin, estado,
                    congelar_scoreboard_min)
                VALUES (?, 'Congelada hub', now() - INTERVAL '2 hours', now() + INTERVAL '30 minutes',
                    'EN_CURSO', 60) RETURNING id
                """, Integer.class, groupId);
        Integer assignment = jdbc.queryForObject("""
                INSERT INTO competencia_problema(competencia_id, problema_id, orden_letra)
                VALUES (?, ?, 'A') RETURNING id
                """, Integer.class, competition, problem);
        jdbc.update("""
                INSERT INTO resolucion_problema(competencia_problema_id, practicante_grupo_id, veredicto,
                    fecha_envio) VALUES (?, ?, 'ACCEPTED', now() - INTERVAL '10 minutes')
                """, assignment, ownerMembership);

        // Congelado: otro practicante no ve el aceptado; el dueño y el coach sí.
        assertThat(acceptedOf(list("/teams/" + groupId + "/members", otherSession), owner.getId())).isZero();
        assertThat(acceptedOf(list("/teams/" + groupId + "/members", ownerSession), owner.getId())).isEqualTo(1);
        assertThat(acceptedOf(list("/teams/" + groupId + "/members", coach), owner.getId())).isEqualTo(1);

        // Al finalizar la competencia el congelamiento deja de aplicar.
        jdbc.update("UPDATE competencia SET estado = 'FINALIZADA' WHERE id = ?", competition);
        assertThat(acceptedOf(list("/teams/" + groupId + "/members", otherSession), owner.getId())).isEqualTo(1);
    }

    private static int acceptedOf(ResponseEntity<List<Map<String, Object>>> response, Integer userId) {
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return response.getBody().stream().filter(member -> userId.equals(member.get("userId"))).findFirst()
                .map(member -> (Integer) member.get("acceptedProblems")).orElseThrow();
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
