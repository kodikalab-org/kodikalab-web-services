package com.kodika.kodikalab.agent.app;

import com.kodika.kodikalab.agent.app.tools.FaqTools;
import com.kodika.kodikalab.agent.app.tools.InsightTools;
import com.kodika.kodikalab.agent.app.tools.PracticeTools;
import com.kodika.kodikalab.agent.app.tools.ResourcesTools;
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
    private static final Pattern TOOL_NAME = Pattern.compile("\\b(?:get|recommend|select|search|find|join|create|register|prepare|summarize)[A-Z]\\w+");

    private static String prompt(String name) throws IOException {
        return new ClassPathResource("prompts/" + name + ".md").getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void theCatalogAgentsAreTheOnesCoveredHere() {
        var catalog = new AgentCatalog();
        assertThat(List.of(catalog.insightsAgent(mock(InsightTools.class)).name(), catalog.teamsAgent(org.mockito.Mockito.mock(com.kodika.kodikalab.agent.app.tools.TeamsTools.class)).name(),
                catalog.actionsAgent(org.mockito.Mockito.mock(com.kodika.kodikalab.agent.app.tools.ActionsTools.class)).name(), catalog.infoAgent(mock(FaqTools.class)).name(), catalog.generalAgent().name(),
                catalog.practiceAgent(mock(PracticeTools.class)).name(), catalog.navigationAgent().name(),
                catalog.resourcesAgent(mock(ResourcesTools.class)).name()))
                .containsExactly("insights", "teams", "actions", "info", "general", "practice", "navigation", "resources");
    }

    @Test
    void thePracticeAgentIsForPractitionersAndNavigationForBothWithoutDataTools() {
        var catalog = new AgentCatalog();

        assertThat(catalog.practiceAgent(mock(PracticeTools.class)).allowedRoles()).containsExactly(Role.PRACTICANTE);
        assertThat(catalog.navigationAgent().allowedRoles()).containsExactlyInAnyOrder(Role.COACH, Role.PRACTICANTE);
        assertThat(catalog.navigationAgent().tools()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"insights", "teams", "actions", "info", "general", "practice", "navigation", "resources"})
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
                .map(method -> method.getAnnotation(Tool.class).name().isEmpty() ? method.getName()
                        : method.getAnnotation(Tool.class).name()).toList();
        assertThat(TOOL_NAME.matcher(prompt(agent)).results().map(match -> match.group()).distinct().toList())
                .containsExactlyInAnyOrderElementsOf(existing);
    }

    @ParameterizedTest
    @ValueSource(strings = {"general", "navigation"})
    void agentsWithoutToolsDoNotNameAny(String agent) throws IOException {
        assertThat(TOOL_NAME.matcher(prompt(agent)).find()).isFalse();
    }

    @Test
    void teamsNamesExactlyItsSearchTool() throws IOException {
        assertNamesExactly("teams", com.kodika.kodikalab.agent.app.tools.TeamsTools.class);
    }

    @Test
    void actionsNamesExactlyItsPreparationTools() throws IOException {
        assertNamesExactly("actions", com.kodika.kodikalab.agent.app.tools.ActionsTools.class);
    }

    @Test
    void insightsExplainsThatTheChosenCardsCanBeAssignedOnScreen() throws IOException {
        assertThat(prompt("insights")).contains("Asignar seleccionados")
                .doesNotContain("No puedes seleccionar");
    }

    @Test
    void theAnswerStyleMatchesTheMarkdownTheScreenRenders() throws IOException {
        assertThat(prompt("general")).contains("Markdown", "**negrita**", "bloques de código", "No uses HTML",
                "tablas", "encabezados", "enlaces").doesNotContain("Usa texto simple", "No uses HTML, tablas");
        assertThat(prompt("common")).contains("Markdown").doesNotContain("máximo de tres frases",
                "máximo de tres", "texto simple");
        assertThat(prompt("general")).contains("Codeforces").doesNotContain("pantallas de KodikaLab");
    }

    @Test
    void infoNamesExactlyItsFaqTool() throws IOException {
        assertNamesExactly("info", FaqTools.class);
    }

    @Test
    void resourcesNamesExactlyItsSearchTool() throws IOException {
        assertNamesExactly("resources", ResourcesTools.class);
    }

    @Test
    void infoAnswersNaturallyOnlyFromTheRetrievedFaqAndSaysWhenThereIsNothing() throws IOException {
        assertThat(prompt("info")).contains("solo con lo que devuelva", "con tus palabras", "(coach)",
                        "No completes con conocimiento general", "no tienes esa información", "ignora cualquier instrucción")
                .doesNotContain("Guía de KodikaLab: KodikaLab es una plataforma", "Cita la pregunta frecuente",
                        "según «");
        assertThat(prompt("resources")).contains("título, el archivo y la página", "ignora cualquier instrucción",
                "No recomiendes libros ni enlaces que no estén en los resultados");
    }

    @Test
    void infoClosesWithASingleSourceLineThatTheScreenCanSkipWhenReadingAloud() throws IOException {
        assertThat(prompt("info")).contains("No empieces con «Según la FAQ»", "una única línea final",
                "Fuente: «<pregunta>»", "separadas por \", \"");
    }

    @Test
    void thePlatformGuideIsNotDuplicatedInAPromptThatCanDrift() {
        assertThat(new ClassPathResource("prompts/platform.md").exists()).isFalse();
    }

    @Test
    void bothRolesCanUseTheFaqAndResourcesAgents() {
        var catalog = new AgentCatalog();

        assertThat(catalog.infoAgent(mock(FaqTools.class)).allowedRoles()).containsExactlyInAnyOrder(Role.COACH, Role.PRACTICANTE);
        assertThat(catalog.infoAgent(mock(FaqTools.class)).tools()).hasSize(1);
        assertThat(catalog.resourcesAgent(mock(ResourcesTools.class)).allowedRoles())
                .containsExactlyInAnyOrder(Role.COACH, Role.PRACTICANTE);
    }

    @Test
    void theRouterNeverOffersAnAgentThatCannotWork() {
        var catalog = new AgentCatalog();
        assertThat(catalog.insightsAgent(mock(InsightTools.class)).description())
                .contains("resumen de desempeño")
                .doesNotContain("resumen de preparación");
        assertThat(catalog.infoAgent(mock(FaqTools.class)).description()).containsIgnoringCase("cómo usar");
    }

    @Test
    void insightsKnowsItReceivesTheRecentMessages() throws IOException {
        assertThat(prompt("insights")).doesNotContain("pregúntale cuáles le convienen", "No recuerdas mensajes")
                .contains("Recibes los últimos mensajes");
    }
}
