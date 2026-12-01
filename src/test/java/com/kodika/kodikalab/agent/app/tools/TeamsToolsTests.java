package com.kodika.kodikalab.agent.app.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import com.kodika.kodikalab.agent.app.context.TeamSearchContext;
import com.kodika.kodikalab.agent.app.dto.ResponseData;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.teams.studygroup.TeamSearchCriteria;
import com.kodika.kodikalab.teams.studygroup.TeamSearchService;
import com.kodika.kodikalab.teams.studygroup.dto.StudyGroupResponse;
import com.kodika.kodikalab.teams.studygroup.GroupStatus;
import com.kodika.kodikalab.teams.studygroup.GroupVisibility;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;

class TeamsToolsTests {
    private final CurrentUserResolver current = mock(CurrentUserResolver.class);
    private final TeamSearchService service = mock(TeamSearchService.class);
    private final TeamSearchContext searches = new TeamSearchContext();
    private final ToolCallback callback = ToolCallbacks.from(new TeamsTools(current, searches, service))[0];
    private final ResponseData data = new ResponseData();
    private final User user = new User();

    @BeforeEach void practitioner() {
        user.setId(7); user.setRole(Role.PRACTICANTE); user.setStatus(UserStatus.ACTIVO);
        when(current.currentUser()).thenReturn(user);
    }

    @Test void schemaHasNoUserOrConversationIdentity() {
        assertThat(callback.getToolDefinition().inputSchema()).contains("availability", "newSearch")
                .doesNotContain("userId", "conversationId", "context");
    }

    @Test void incompleteAndAmbiguousMessagesAskWithoutSearching() {
        assertThat(call("{\"availability\":\"?\"}")).contains("INSUFFICIENT_DATA", "Aclara", "nivel");
        assertThat(data.toResponse("a", "teams", "texto").teams()).isNull();
        verifyNoInteractions(service);
    }

    @Test void completesThePreviousMessageAndReturnsRealCardsWithoutPrivateFields() {
        call("{\"availability\":\"martes\"}");
        var criteria = new TeamSearchCriteria("martes", "Div3", List.of());
        when(service.search(criteria)).thenReturn(List.of(new TeamSearchService.Match(new StudyGroupResponse(8,
                "Grupo real", "Descripción", "Div3", 10, "martes", GroupStatus.ACTIVO, GroupVisibility.PUBLICO, 3), List.of())));
        assertThat(call("{\"level\":\"Div3\"}")).contains("OK");
        verify(service).search(criteria);
        var cards = data.toResponse("a", "teams", "texto").teams();
        assertThat(cards).singleElement().satisfies(card -> {
            assertThat(card.name()).isEqualTo("Grupo real"); assertThat(card.differences()).isEmpty();
            assertThat(card.maxCapacity()).isEqualTo(10); assertThat(card.activeMembers()).isEqualTo(3); assertThat(card.full()).isFalse();
        });
        assertThat(cards.toString()).doesNotContain("invitationCode", "description", "members");
    }

    @Test void returnsAlternativesAndDifferencesInServerOrder() {
        when(service.search(any())).thenReturn(List.of(match(2, List.of("Nivel distinto")),
                match(1, List.of("Nivel distinto", "Horario no verificable"))));
        assertThat(call("{\"availability\":\"martes\",\"level\":\"Div3\"}")).contains("No hay coincidencias completas");
        assertThat(data.toResponse("a", "teams", "texto").teams()).extracting(c -> c.groupId()).containsExactly(2, 1);
    }

    @Test void noEligibleGroupsDoesNotInventAlternatives() {
        assertThat(call("{\"availability\":\"cualquier horario\",\"level\":\"cualquier nivel\"}")).contains("No hay grupos elegibles");
        assertThat(data.toResponse("a", "teams", "texto").teams()).isEmpty();
    }

    @Test void rejectsOtherRolesBeforeReadingOrStoringContext() {
        user.setRole(Role.COACH);
        assertThat(call("{}")).contains("DENIED"); verifyNoInteractions(service);
        assertThat(searches.find(7, "a")).isEmpty();
    }

    private String call(String body) {
        return callback.call(body, new ToolContext(Map.of(ResponseData.CONTEXT_KEY, data,
                TeamSearchContext.CONVERSATION_KEY, "a")));
    }

    private TeamSearchService.Match match(int id, List<String> differences) {
        return new TeamSearchService.Match(new StudyGroupResponse(id, "Grupo " + id, null, "Div2", 10,
                "jueves", GroupStatus.ACTIVO, GroupVisibility.PUBLICO, 3), differences);
    }
}
