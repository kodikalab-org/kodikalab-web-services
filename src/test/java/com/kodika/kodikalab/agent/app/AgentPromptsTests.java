package com.kodika.kodikalab.agent.app;

import com.kodika.kodikalab.agent.app.tools.InsightTools;
import com.kodika.kodikalab.agent.app.tools.PracticeTools;
import com.kodika.kodikalab.users.Role;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.core.io.ClassPathResource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentPromptsTests {
    private static final Pattern TOOL_NAME = Pattern.compile("\\b(?:get|recommend|select|search|find|join|create|register)[A-Z]\\w+");

    private static String prompt(String name) throws IOException {
        return new ClassPathResource("prompts/" + name + ".md").getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void theCatalogAgentsAreTheOnesCoveredHere() {
        var catalog = new AgentCatalog();
        assertThat(List.of(catalog.insightsAgent(mock(InsightTools.class)).name(), catalog.teamsAgent(org.mockito.Mockito.mock(com.kodika.kodikalab.agent.app.tools.TeamsTools.class)).name(),
                catalog.actionsAgent(org.mockito.Mockito.mock(com.kodika.kodikalab.agent.app.tools.ActionsTools.class)).name(), catalog.infoAgent().name(), catalog.generalAgent().name(),
                catalog.practiceAgent(mock(PracticeTools.class)).name(), catalog.navigationAgent().name()))
                .containsExactly("insights", "teams", "actions", "info", "general", "practice", "navigation");
    }

    @Test
    void thePracticeAgentIsForPractitionersAndNavigationForBothWithoutDataTools() {
        var catalog = new AgentCatalog();

        assertThat(catalog.practiceAgent(mock(PracticeTools.class)).allowedRoles()).containsExactly(Role.PRACTICANTE);
        assertThat(catalog.navigationAgent().allowedRoles()).containsExactlyInAnyOrder(Role.COACH, Role.PRACTICANTE);
        assertThat(catalog.navigationAgent().tools()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"insights", "teams", "actions", "info", "general", "practice", "navigation"})
    void everyAgentStatesItsSpecialtyHowItWorksAndItsLimits(String agent) throws IOException {
        assertThat(prompt(agent)).contains("## Especialidad", "## Cómo trabajar", "## Límites");
    }

    @Test
    void insightsNamesExactlyTheToolsThatExist() throws IOException {
        assertNamesExactly("insights", InsightTools.class);
    }

    @Test
    void practiceNamesExactlyTheToolsThatExist() throws IOException {
        assertNamesExactly("practice", PracticeTools.class);
    }

    private static void assertNamesExactly(String agent, Class<?> tools) throws IOException {
        var existing = Arrays.stream(tools.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(Tool.class))
                .map(method -> method.getAnnotation(Tool.class).name()).toList();
        assertThat(TOOL_NAME.matcher(prompt(agent)).results().map(match -> match.group()).distinct().toList())
                .containsExactlyInAnyOrderElementsOf(existing);
    }

    @ParameterizedTest
    @ValueSource(strings = {"actions", "info", "general", "navigation"})
    void agentsWithoutToolsDoNotNameAny(String agent) throws IOException {
        assertThat(TOOL_NAME.matcher(prompt(agent)).find()).isFalse();
    }

    @Test
    void teamsNamesExactlyItsSearchTool() throws IOException {
        assertNamesExactly("teams", com.kodika.kodikalab.agent.app.tools.TeamsTools.class);
    }

    @Test
    void insightsExplainsThatTheChosenCardsCanBeAssignedOnScreen() throws IOException {
        assertThat(prompt("insights")).contains("Asignar seleccionados")
                .doesNotContain("No puedes seleccionar");
    }

    @Test
    void theConversationalAgentMayUseOnlyASmallMarkdownSubset() throws IOException {
        assertThat(prompt("general")).contains("Markdown", "**negrita**", "bloques de código", "No uses HTML")
                .doesNotContain("Usa texto simple");
    }

    @Test
    void insightsDoesNotAskForAnAnswerItCannotRemember() throws IOException {
        assertThat(prompt("insights")).doesNotContain("pregúntale cuáles le convienen")
                .contains("No recuerdas mensajes anteriores");
    }
}
