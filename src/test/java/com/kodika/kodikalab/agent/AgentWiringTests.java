package com.kodika.kodikalab.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.kodika.kodikalab.agent.app.AgentCatalog;
import com.kodika.kodikalab.agent.app.context.UserContextBuilder;
import com.kodika.kodikalab.agent.app.navigation.NavigationWorkflow;
import com.kodika.kodikalab.agent.app.tools.FaqTools;
import com.kodika.kodikalab.agent.app.tools.InsightTools;
import com.kodika.kodikalab.agent.app.tools.PracticeTools;
import com.kodika.kodikalab.agent.app.tools.ResourcesTools;
import com.kodika.kodikalab.agent.core.AgentDefinition;
import com.kodika.kodikalab.agent.core.AgentRateLimiter;
import com.kodika.kodikalab.agent.core.AgentService;
import com.kodika.kodikalab.agent.core.routing.RoutingWorkflow;
import com.kodika.kodikalab.analytics.TeamTopicReportService;
import com.kodika.kodikalab.knowledge.KnowledgeSearchService;
import com.kodika.kodikalab.analytics.TopicProgressService;
import com.kodika.kodikalab.problems.codeforces.CodeforcesProblemCatalog;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfileService;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesClient;
import com.kodika.kodikalab.recommendations.PracticeRecommendationService;
import com.kodika.kodikalab.recommendations.PractitionerTrainingService;
import com.kodika.kodikalab.recommendations.ProblemRecommendationService;
import com.kodika.kodikalab.teams.studygroup.StudyGroupService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

/** The agent beans can be built by Spring without a database; the services they call are mocks. */
class AgentWiringTests {

    @Test
    void springBuildsTheOrchestratorWithEveryAgent() {
        try (var context = new AnnotationConfigApplicationContext()) {
            for (Class<?> service : List.of(CurrentUserResolver.class, StudyGroupService.class,
                    TeamTopicReportService.class, com.kodika.kodikalab.analytics.TeamPerformanceSummaryService.class,
                    TopicProgressService.class, ProblemRecommendationService.class, com.kodika.kodikalab.recommendations.MemberRecommendationService.class,
                    PractitionerProfileService.class, CodeforcesProblemCatalog.class, CodeforcesClient.class,
                    com.kodika.kodikalab.teams.groupmembership.GroupMembershipService.class,
                    KnowledgeSearchService.class)) {
                register(context, service);
            }
            register(context, com.kodika.kodikalab.teams.studygroup.TeamSearchService.class);
            register(context, com.kodika.kodikalab.agent.app.actions.ActionService.class);
            context.register(com.kodika.kodikalab.agent.app.tools.ActionsTools.class,
                    com.kodika.kodikalab.agent.app.context.PendingActionStore.class);
            context.register(com.kodika.kodikalab.agent.app.context.TeamSearchContext.class,
                    com.kodika.kodikalab.agent.app.tools.TeamsTools.class, AgentCatalog.class, InsightTools.class, PracticeTools.class, FaqTools.class,
                    ResourcesTools.class, AgentService.class,
                    RoutingWorkflow.class, NavigationWorkflow.class, UserContextBuilder.class,
                    AgentRateLimiter.class, PractitionerTrainingService.class, PracticeRecommendationService.class,
                    com.kodika.kodikalab.recommendations.CandidateSampler.class,
                    com.kodika.kodikalab.recommendations.TeamSolvedService.class,
                    com.kodika.kodikalab.recommendations.CodeforcesProfileSummaryService.class);

            context.refresh();

            assertThat(context.getBean(AgentService.class)).isNotNull();
            assertThat(context.getBeansOfType(AgentDefinition.class).values()).extracting(AgentDefinition::name)
                    .containsExactlyInAnyOrder("insights", "teams", "actions", "info", "general", "practice",
                            "navigation", "resources");
            Object teamTools = context.getBean(com.kodika.kodikalab.agent.app.tools.TeamsTools.class);
            for (AgentDefinition agent : context.getBeansOfType(AgentDefinition.class).values()) {
                if (agent.name().equals("teams")) {
                    assertThat(agent.tools()).containsExactly(teamTools);
                    assertThat(agent.allowedRoles()).containsExactly(com.kodika.kodikalab.users.Role.PRACTICANTE);
                } else {
                    assertThat(agent.tools()).doesNotContain(teamTools);
                }
            }
        }
    }

    private static <T> void register(AnnotationConfigApplicationContext context, Class<T> type) {
        context.registerBean(type, () -> mock(type));
    }
}
