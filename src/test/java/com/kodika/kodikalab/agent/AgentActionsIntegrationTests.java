package com.kodika.kodikalab.agent;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.kodika.kodikalab.agent.app.actions.*;
import com.kodika.kodikalab.agent.app.context.PendingActionStore;
import com.kodika.kodikalab.agent.app.context.PendingActionStore.*;
import com.kodika.kodikalab.common.exception.ConflictException;
import com.kodika.kodikalab.support.Bearer;
import com.kodika.kodikalab.teams.studygroup.StudyGroupService;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import com.jayway.jsonpath.JsonPath;

@SpringBootTest(properties={"spring.ai.model.chat=none","spring.ai.model.embedding=none"})
@AutoConfigureMockMvc(print=MockMvcPrint.NONE)
@EnabledIfEnvironmentVariable(named="US19_TEST_DB_URL",matches=".+")
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class AgentActionsIntegrationTests {
    private static final String SCHEMA = "us19_test_" + UUID.randomUUID().toString().replace("-", "");
    private static boolean schemaCreated;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired ActionService actions;
    @Autowired PendingActionStore store;
    @MockitoSpyBean StudyGroupService groups;
    Account coach;
    String passwordHash;
    String session;
    int teamId;
    int competitionId;
    String conversation;
    String teamName;
    private static Connection connect() throws SQLException {
        if (!"jdbc:postgresql://127.0.0.1:55432/kodikalab_us11_14_test".equals(System.getenv("US19_TEST_DB_URL"))) {
            throw new IllegalStateException("Solo se permite la base aislada de pruebas");
        }
        return DriverManager.getConnection(System.getenv("US19_TEST_DB_URL"),
                System.getenv().getOrDefault("US19_TEST_DB_USER", "postgres"),
                System.getenv().getOrDefault("US19_TEST_DB_PASSWORD", ""));
    }

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws SQLException {
        try (Connection connection = connect(); var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + SCHEMA);
            schemaCreated = true;
        }
        registry.add("spring.datasource.url", () -> System.getenv("US19_TEST_DB_URL"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("US19_TEST_DB_USER", "postgres"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("US19_TEST_DB_PASSWORD", ""));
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


    @BeforeEach void setup() throws Exception {
        passwordHash=encoder.encode("Password123"); coach=account("COACH"); session=login(coach);
        teamName="Equipo US19 "+UUID.randomUUID().toString().substring(0,8);teamId=team();competitionId=competition(teamId,"FINALIZADA",1);conversation=UUID.randomUUID().toString();
    }
    @AfterEach void clearIdentity() { SecurityContextHolder.clearContext(); }
    private void as(Account account) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(account.email(),null,"ROLE_COACH","ROLE_PRACTICANTE"));
    }
    private Entry draft(String name) {
        as(coach); return actions.prepare(conversation,Type.CREATE_GROUP,Map.of("name",name,"draft",true));
    }
    private org.springframework.test.web.servlet.ResultActions decide(Entry entry, String token, String operation) throws Exception {
        var request=post("/api/agent/"+operation).contextPath("/api").contentType(MediaType.APPLICATION_JSON)
                .content("{\"conversationId\":\""+entry.conversationId()+"\",\"actionId\":\""+entry.id()+"\"}");
        if(token!=null) request.with(Bearer.of(token));
        return mvc.perform(request);
    }
    private int count(String name) { return jdbc.queryForObject("SELECT count(*) FROM grupo_estudio WHERE nombre=?",Integer.class,name); }

    @Test void createRequiresButtonConfirmationAndRetryDoesNotDuplicate() throws Exception {
        Entry entry=draft("Borrador confirmado"); assertThat(count("Borrador confirmado")).isZero();
        decide(entry,session,"confirm").andExpect(status().isOk()).andExpect(jsonPath("$.action.status").value("EXECUTED"));
        decide(entry,session,"confirm").andExpect(status().isOk());
        assertThat(count("Borrador confirmado")).isEqualTo(1);
    }
    @Test void cancellationExpiredAndSubstitutedActionsDoNotWrite() throws Exception {
        Entry cancelled=draft("Cancelado US19"); decide(cancelled,session,"reject").andExpect(status().isOk());
        decide(cancelled,session,"confirm").andExpect(status().isConflict());
        Entry replaced=draft("Anterior US19"); draft("Nuevo US19");
        decide(replaced,session,"confirm").andExpect(status().isConflict());
        assertThat(count("Cancelado US19")+count("Anterior US19")+count("Nuevo US19")).isZero();
        String unknown=UUID.randomUUID().toString();
        mvc.perform(post("/api/agent/confirm").contextPath("/api").with(Bearer.of(session)).contentType(MediaType.APPLICATION_JSON)
            .content("{\"conversationId\":\""+conversation+"\",\"actionId\":\""+unknown+"\"}")).andExpect(status().isConflict());
    }
    @Test void authorizationIsRepeatedAtConfirmationAndParametersCannotBeReplaced() throws Exception {
        Entry entry=draft("Protegido US19");
        decide(entry,null,"confirm").andExpect(status().isUnauthorized());
        decide(entry,login(account("COACH")),"confirm").andExpect(status().isNotFound());
        mvc.perform(post("/api/agent/confirm").contextPath("/api").with(Bearer.of(session)).contentType(MediaType.APPLICATION_JSON)
            .content("{\"conversationId\":\""+conversation+"\",\"actionId\":\""+entry.id()+"\",\"name\":\"Otro\"}")).andExpect(status().isBadRequest());
        jdbc.update("UPDATE usuario SET estado_cuenta='SUSPENDIDO' WHERE id=?",coach.id());
        decide(entry,session,"confirm").andExpect(status().isForbidden());
        assertThat(count("Protegido US19")).isZero();
    }
    @Test void concurrentConfirmationsCreateOnlyOneGroup() throws Exception {
        Entry entry=draft("Concurrente US19"); CountDownLatch start=new CountDownLatch(1);
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()) {
            var jobs=java.util.stream.IntStream.range(0,8).mapToObj(i->executor.submit(()->{
                start.await();return decide(entry,session,"confirm").andReturn().getResponse().getStatus();
            })).toList();
            start.countDown();for(var job:jobs) assertThat(job.get(15,TimeUnit.SECONDS)).isIn(200,409);
        }
        assertThat(count("Concurrente US19")).isEqualTo(1);
    }
    @Test void exceptionAfterAnActualInsertRollsBackTheWholeAction() throws Exception {
        Entry entry=draft("Rollback US19");
        doAnswer(invocation->{invocation.callRealMethod();throw new ConflictException("Fallo de prueba posterior a INSERT");})
            .when(groups).createGroup(any());
        decide(entry,session,"confirm").andExpect(status().isConflict());
        assertThat(count("Rollback US19")).isZero();
        decide(entry,session,"confirm").andExpect(status().isConflict());
    }
    @Test void officialResultWritesOnlyAfterConfirmationAndPreservesPublicationRules() throws Exception {
        as(coach);Entry entry=actions.prepare(conversation,Type.OFFICIAL_RESULT,Map.of("teamName",teamName,"competitionName","Final US19","finalPosition",2,"solvedProblems",0,"confirm",true));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM resultado_oficial_competencia WHERE competencia_id=?",Integer.class,competitionId)).isZero();
        decide(entry,session,"confirm").andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT estado FROM resultado_oficial_competencia WHERE competencia_id=?",String.class,competitionId)).isEqualTo("CONFIRMADO");
        decide(entry,session,"confirm").andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM resultado_oficial_competencia WHERE competencia_id=?",Integer.class,competitionId)).isEqualTo(1);
    }
    @Test void practitionerJoinIsIndependentOfPreparationAndCoachCannotUseIt() throws Exception {
        Account practitioner=account("PRACTICANTE");String token=login(practitioner);as(practitioner);
        Entry entry=actions.prepare(conversation,Type.JOIN_GROUP,Map.of("groupName",teamName));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM practicante_grupo WHERE grupo_id=?",Integer.class,teamId)).isZero();
        decide(entry,token,"confirm").andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT estado FROM practicante_grupo WHERE grupo_id=? AND practicante_id=?",String.class,teamId,practitioner.id())).isEqualTo("ACTIVO");
        as(coach);assertThatThrownBy(()->actions.prepare(UUID.randomUUID().toString(),Type.JOIN_GROUP,Map.of("groupName",teamName))).isInstanceOf(com.kodika.kodikalab.common.exception.ForbiddenException.class);
    }
    @Test void differentActionsCannotExceedTheLastAvailablePlace() throws Exception {
        jdbc.update("UPDATE grupo_estudio SET cupo_maximo=1 WHERE id=?",teamId);
        Account one=account("PRACTICANTE"),two=account("PRACTICANTE");
        String tokenOne=login(one),tokenTwo=login(two);
        as(one);Entry first=actions.prepare(UUID.randomUUID().toString(),Type.JOIN_GROUP,Map.of("groupName",teamName));
        as(two);Entry second=actions.prepare(UUID.randomUUID().toString(),Type.JOIN_GROUP,Map.of("groupName",teamName));
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()) {
            var a=executor.submit(()->decide(first,tokenOne,"confirm").andReturn().getResponse().getStatus());
            var b=executor.submit(()->decide(second,tokenTwo,"confirm").andReturn().getResponse().getStatus());
            assertThat(java.util.List.of(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS))).containsExactlyInAnyOrder(200,409);
        }
        int actual=jdbc.queryForObject("SELECT count(*) FROM practicante_grupo WHERE grupo_id=? AND estado='ACTIVO'",Integer.class,teamId);
        assertThat(actual).isEqualTo(1);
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

    private int team() {
        return jdbc.queryForObject("""
                INSERT INTO grupo_estudio(coach_id, nombre, nivel_esperado, codigo_invitacion)
                VALUES (?, ?, 'Div3', ?) RETURNING id
                """, Integer.class, coach.id(), teamName, UUID.randomUUID().toString().substring(0, 20));
    }

    private int competition(int groupId, String state, int daysAgo) {
        return jdbc.queryForObject("""
                INSERT INTO competencia(grupo_id, nombre_evento, fecha_inicio, fecha_fin, estado)
                VALUES (?, 'Final US19', CURRENT_TIMESTAMP - (? * INTERVAL '1 day') - INTERVAL '6 hours',
                    CURRENT_TIMESTAMP - (? * INTERVAL '1 day') - INTERVAL '1 hour', ?) RETURNING id
                """, Integer.class, groupId, daysAgo, daysAgo, state);
    }

    private String login(Account account) throws Exception {
        var result = mvc.perform(post("/api/auth/login").contextPath("/api").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + account.email() + "\",\"password\":\"Password123\"}"))
                .andExpect(status().isOk()).andReturn();
        String token = Bearer.tokenFrom(result.getResponse().getContentAsString());
        assertThat(token).isNotBlank();
        return token;
    }

    private record Account(int id,String email) { }
}
