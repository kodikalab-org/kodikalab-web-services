package com.kodika.kodikalab.teams.groupmembership;

import static org.assertj.core.api.Assertions.*;
import com.kodika.kodikalab.common.exception.ConflictException;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.*;

@SpringBootTest(properties={"spring.ai.model.chat=none","spring.ai.model.embedding=none"})
@EnabledIfEnvironmentVariable(named="US19_TEST_DB_URL",matches=".+")
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class GroupMembershipConcurrencyIntegrationTests {
    private static final String SCHEMA="membership_concurrency_"+UUID.randomUUID().toString().replace("-","");
    private static boolean schemaCreated;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired GroupMembershipService memberships;
    Account coach;
    String passwordHash;
    String teamName;
    int teamId;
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



    @BeforeEach void setup() {
        passwordHash=encoder.encode("Password123");coach=account("COACH");
        teamName="Cupo "+UUID.randomUUID().toString().substring(0,8);teamId=team();
        jdbc.update("UPDATE grupo_estudio SET cupo_maximo=1 WHERE id=?",teamId);
    }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @ParameterizedTest
    @CsvSource({"JOIN,JOIN","JOIN,CODE","JOIN,ACCEPT","JOIN,READMIT","ACCEPT,READMIT","READMIT,READMIT","CODE,ACCEPT"})
    void everyIncorporationUsesTheSameGroupLock(String firstMode,String secondMode) throws Exception {
        Account one=account("PRACTICANTE"),two=account("PRACTICANTE");
        int first=existing(one,firstMode),second=existing(two,secondMode);
        CountDownLatch start=new CountDownLatch(1);
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()) {
            var a=executor.submit(()->{start.await();return incorporate(one,firstMode,first);});
            var b=executor.submit(()->{start.await();return incorporate(two,secondMode,second);});
            start.countDown();
            assertThat(java.util.List.of(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS)))
                .as("Una incorporación y un rechazo por cupo, sin bloqueo mutuo").containsExactlyInAnyOrder(true,false);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM practicante_grupo WHERE grupo_id=? AND estado='ACTIVO'",Integer.class,teamId)).isEqualTo(1);
    }
    private int existing(Account user,String mode) {
        if(!mode.equals("ACCEPT")&&!mode.equals("READMIT")) return 0;
        return jdbc.queryForObject("INSERT INTO practicante_grupo(grupo_id,practicante_id,estado) VALUES (?,?,?) RETURNING id",
            Integer.class,teamId,user.id(),mode.equals("ACCEPT")?"PENDIENTE":"EXPULSADO");
    }
    private boolean incorporate(Account user,String mode,int member) {
        Account actor=mode.equals("ACCEPT")||mode.equals("READMIT")?coach:user;
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(actor.email(),null,"ROLE_COACH","ROLE_PRACTICANTE"));
        try {
            switch(mode) {
                case "JOIN" -> memberships.requestJoin(teamId,null);
                case "CODE" -> memberships.joinByCode(jdbc.queryForObject("SELECT codigo_invitacion FROM grupo_estudio WHERE id=?",String.class,teamId));
                case "ACCEPT" -> memberships.reviewRequest(teamId,member,MembershipDecision.ACEPTAR,null);
                case "READMIT" -> memberships.reviewRequest(teamId,member,MembershipDecision.READMITIR,null);
                default -> throw new IllegalArgumentException(mode);
            }
            return true;
        } catch(ConflictException expected) { return false; }
        finally { SecurityContextHolder.clearContext(); }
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
                """, Integer.class, coach.id(), teamName, UUID.randomUUID().toString().substring(0, 20).toUpperCase(java.util.Locale.ROOT));
    }

    private record Account(int id,String email) { }
}
