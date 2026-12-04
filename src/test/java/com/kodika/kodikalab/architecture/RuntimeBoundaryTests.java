package com.kodika.kodikalab.architecture;

import com.kodika.kodikalab.analytics.TeamRankingSnapshot;
import com.kodika.kodikalab.competitions.category.Category;
import com.kodika.kodikalab.competitions.competition.Competition;
import com.kodika.kodikalab.competitions.bibliography.ProblemBibliography;
import com.kodika.kodikalab.competitions.competitionaccess.CompetitionAccess;
import com.kodika.kodikalab.competitions.competitionproblem.CompetitionProblem;
import com.kodika.kodikalab.competitions.problemresolution.ProblemResolution;
import com.kodika.kodikalab.competitions.officialresult.OfficialResult;
import com.kodika.kodikalab.problems.material.Material;
import com.kodika.kodikalab.problems.problem.Problem;
import com.kodika.kodikalab.problems.problemtopic.ProblemTopic;
import com.kodika.kodikalab.problems.topic.Topic;
import com.kodika.kodikalab.profiles.coach.CoachProfile;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfile;
import com.kodika.kodikalab.teams.groupmembership.GroupMembership;
import com.kodika.kodikalab.security.JwtService;
import com.kodika.kodikalab.support.Bearer;
import com.kodika.kodikalab.agent.history.AgentConversation;
import com.kodika.kodikalab.agent.history.AgentMessage;
import com.kodika.kodikalab.teams.studygroup.StudyGroup;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserRepository;
import com.kodika.kodikalab.users.UserStatus;
import jakarta.persistence.EntityManagerFactory;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Update these boundaries deliberately. Template controllers of problems have no
 * handler methods yet, so they must not publish any endpoint until their user story adds one.
 */
@SpringBootTest
@AutoConfigureMockMvc
class RuntimeBoundaryTests {
    @Autowired ApplicationContext context;
    @Autowired EntityManagerFactory entityManagerFactory;
    @Autowired RequestMappingHandlerMapping mappings;
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired JwtService jwt;

    @Test
    void onlyOfficialErdPersistenceIsRegistered() {
        assertThat(entityManagerFactory.getMetamodel().getEntities().stream()
                .map(entity -> entity.getJavaType().getName()).toList())
                .containsExactlyInAnyOrder(User.class.getName(), PractitionerProfile.class.getName(),
                        CoachProfile.class.getName(), StudyGroup.class.getName(), GroupMembership.class.getName(),
                        Competition.class.getName(), CompetitionProblem.class.getName(),
                        ProblemResolution.class.getName(), Category.class.getName(), Problem.class.getName(),
                        Topic.class.getName(), ProblemTopic.class.getName(), Material.class.getName(),
                        TeamRankingSnapshot.class.getName(), OfficialResult.class.getName(),
                        AgentConversation.class.getName(), AgentMessage.class.getName(),
                        CompetitionAccess.class.getName(), ProblemBibliography.class.getName());
        assertThat(context.getBeansOfType(JpaRepository.class).keySet())
                .containsExactlyInAnyOrder("userRepository", "practitionerProfileRepository",
                        "coachProfileRepository", "studyGroupRepository", "groupMembershipRepository",
                        "competitionRepository", "competitionProblemRepository", "problemResolutionRepository",
                        "categoryRepository", "problemRepository", "topicRepository", "problemTopicRepository",
                        "materialRepository", "teamRankingSnapshotRepository", "officialResultRepository",
                        "agentConversationRepository", "agentMessageRepository",
                        "competitionAccessRepository", "problemBibliographyRepository");
        assertThat(context.containsBean("legacyAuthController")).isFalse();
        assertThat(context.containsBean("legacyAuthService")).isFalse();
    }

    @Test
    void onlyImplementedBusinessEndpointsArePublished() {
        assertThat(mappings.getHandlerMethods().entrySet().stream()
                .filter(entry -> entry.getValue().getBeanType().getPackageName()
                        .startsWith("com.kodika.kodikalab"))
                .flatMap(entry -> entry.getKey().getPatternValues().stream()).toList())
                .containsExactlyInAnyOrder("/health", "/auth/register", "/auth/login", "/auth/recovery", "/auth/recovery-code",
                        "/auth/password-reset/request", "/auth/password-reset/verify", "/auth/password-reset/confirm",
                        "/users/me", "/users/me", "/users/me/codeforces/stats",
                        "/analytics/teams/{teamId}/standings", "/analytics/teams/{teamId}/weaknesses", "/analytics/teams/{teamId}/summary",
                        "/competitions",
                        "/competitions", "/competitions/{competitionId}/status", "/competitions/{competitionId}/standings",
                        "/competitions/{competitionId}/official-result", "/competitions/{competitionId}/official-result",
                        "/competitions/{competitionId}/official-result", "/competitions/teams/{teamId}/official-results",
                        "/competitions/teams/{teamId}/problems/{competitionProblemId}/resolutions",
                        "/competitions/teams/{teamId}/problems/{competitionProblemId}/resolutions/codeforces",
                        "/competitions/{competitionId}/access",
                        "/analytics/teams/{teamId}/progress/me", "/analytics/teams/{teamId}/progress/me/topics",
                        "/teams", "/teams", "/teams/me", "/teams/{id}/join", "/teams/join-by-code", "/teams/{id}/memberships",
                        "/teams/{id}/memberships/{memberId}", "/teams/{id}/draft", "/teams/{id}/publish",
                        "/teams/{id}/memberships/{memberId}/clarification",
                        "/teams/{id}", "/teams/{id}/archive", "/teams/{id}/leave", "/teams/{id}/members",
                        "/problems", "/problems", "/problems/assign", "/problems/assigned",
                        "/problems/codeforces/import", "/problems/codeforces/search",
                        "/problems/assigned/{competitionProblemId}", "/agent/chat", "/agent/transcribe", "/agent/confirm", "/agent/reject",
                        "/agent/conversations", "/agent/conversations/{id}", "/agent/conversations/{id}",
                        "/agent/conversations/{id}", "/knowledge/resources",
                        "/knowledge/resources/for-problem/{competitionProblemId}", "/knowledge/documents",
                        "/knowledge/documents", "/knowledge/documents/{documentId}",
                        "/problems/bibliography/search", "/competitions/{competitionId}/bibliography",
                        "/problems/assigned/{competitionProblemId}/bibliography",
                        "/problems/assigned/{competitionProblemId}/bibliography",
                        "/problems/assigned/{competitionProblemId}/bibliography/{entryId}");
    }

    @Test
    @Transactional
    void documentManagementIsOnlyForCoachesButResourcesAreForEveryone() throws Exception {
        User practitioner = new User();
        practitioner.setFullName("Prueba Recursos");
        practitioner.setEmail("recursos." + UUID.randomUUID() + "@test.com");
        practitioner.setPasswordHash("$2a$10$sin-uso");
        practitioner.setRole(Role.PRACTICANTE);
        practitioner.setStatus(UserStatus.ACTIVO);
        practitioner.setCreatedAt(OffsetDateTime.now());
        users.saveAndFlush(practitioner);
        var token = Bearer.of(jwt.issue(practitioner).token());

        mvc.perform(get("/api/knowledge/documents").contextPath("/api").with(token)).andExpect(status().isForbidden());
        mvc.perform(get("/api/knowledge/documents").contextPath("/api")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/knowledge/resources").contextPath("/api")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/knowledge/documents/" + UUID.randomUUID()).contextPath("/api").with(token))
                .andExpect(status().isForbidden());
    }

    @Test
    @Transactional
    void removedPlaceholderEndpointsReturn404InsteadOfFakeSuccess() throws Exception {
        // Una cuenta temporal (se revierte al terminar el test) para recorrer las rutas con un token válido.
        User account = new User();
        account.setFullName("Prueba Limites");
        account.setEmail("limites." + UUID.randomUUID() + "@test.com");
        account.setPasswordHash("$2a$10$sin-uso");
        account.setRole(Role.COACH);
        account.setStatus(UserStatus.ACTIVO);
        account.setCreatedAt(OffsetDateTime.now());
        users.saveAndFlush(account);
        var token = Bearer.of(jwt.issue(account).token());

        // GET /teams lista los grupos disponibles (US-04/US-05).
        mvc.perform(get("/api/teams").contextPath("/api").with(token)).andExpect(status().isOk());
        for (String path : new String[]{"/analytics/teams/1/topics"}) {
            mvc.perform(get("/api" + path).contextPath("/api").with(token)).andExpect(status().isNotFound());
        }
        // El catálogo y los problemas asignados (US-07/US-08) existen y exigen token: sin él, 401 y no 404.
        for (String path : new String[]{"/problems", "/problems/assigned", "/problems/assigned/1"}) {
            mvc.perform(get("/api" + path).contextPath("/api")).andExpect(status().isUnauthorized());
        }
        // GET /competitions lista las competencias de un equipo: exige teamId, por eso sin él responde 400 y no 200.
        mvc.perform(get("/api/competitions").contextPath("/api").with(token)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/assistant/query").contextPath("/api").with(token)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());
        // Sin token, cualquier ruta (incluso inexistente) responde 401: la API no revela qué rutas existen.
        mvc.perform(get("/api/teams").contextPath("/api")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/competitions").contextPath("/api")).andExpect(status().isUnauthorized());
    }
}
