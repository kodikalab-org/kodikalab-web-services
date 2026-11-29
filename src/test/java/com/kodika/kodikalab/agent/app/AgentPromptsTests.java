package com.kodika.kodikalab.agent.app;

import com.kodika.kodikalab.agent.app.tools.InsightTools;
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
    private static final Pattern TOOL_NAME = Pattern.compile("\\b(?:get|recommend|search|find|join|create|register)[A-Z]\\w+");

    private static String prompt(String name) throws IOException {
        return new ClassPathResource("prompts/" + name + ".md").getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void theCatalogAgentsAreTheOnesCoveredHere() {
        var catalog = new AgentCatalog();
        assertThat(List.of(catalog.insightsAgent(mock(InsightTools.class)).name(), catalog.teamsAgent().name(),
                catalog.actionsAgent().name(), catalog.infoAgent().name(), catalog.generalAgent().name()))
                .containsExactly("insights", "teams", "actions", "info", "general");
    }

    @ParameterizedTest
    @ValueSource(strings = {"insights", "teams", "actions", "info", "general"})
    void everyAgentStatesItsSpecialtyHowItWorksAndItsLimits(String agent) throws IOException {
        assertThat(prompt(agent)).contains("## Especialidad", "## Cómo trabajar", "## Límites");
    }

    @Test
    void insightsNamesExactlyTheToolsThatExist() throws IOException {
        var existing = Arrays.stream(InsightTools.class.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(Tool.class))
                .map(method -> method.getAnnotation(Tool.class).name()).toList();
        assertThat(TOOL_NAME.matcher(prompt("insights")).results().map(match -> match.group()).distinct().toList())
                .containsExactlyInAnyOrderElementsOf(existing);
    }

    @ParameterizedTest
    @ValueSource(strings = {"teams", "actions", "info", "general"})
    void agentsWithoutToolsDoNotNameAny(String agent) throws IOException {
        assertThat(TOOL_NAME.matcher(prompt(agent)).find()).isFalse();
    }

    @Test
    void insightsDoesNotAskForAnAnswerItCannotRemember() throws IOException {
        assertThat(prompt("insights")).doesNotContain("pregúntale cuáles le convienen")
                .contains("No recuerdas mensajes anteriores");
    }
}
