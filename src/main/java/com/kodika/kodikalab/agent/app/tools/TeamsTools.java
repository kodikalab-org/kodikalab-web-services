package com.kodika.kodikalab.agent.app.tools;

import com.kodika.kodikalab.agent.app.context.TeamSearchContext;
import com.kodika.kodikalab.agent.app.dto.ResponseData;
import com.kodika.kodikalab.agent.app.dto.TeamMatchInfo;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.teams.studygroup.TeamSearchService;
import com.kodika.kodikalab.teams.studygroup.TeamSearchCriteria;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.UserStatus;
import java.util.List;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

@Component
public class TeamsTools {
    private final CurrentUserResolver currentUser;
    private final TeamSearchContext searches;
    private final TeamSearchService service;

    public TeamsTools(CurrentUserResolver currentUser, TeamSearchContext searches, TeamSearchService service) {
        this.currentUser = currentUser;
        this.searches = searches;
        this.service = service;
    }

    @Tool(name = "searchTeams", description = "Searches real eligible groups for the practitioner. Always call this "
            + "even for incomplete requests: it stores criteria and explains what to clarify without querying groups. "
            + "Cards and differences come from Java; never invent groups, matches or scores.")
    public ToolOutcome searchTeams(
            @ToolParam(required = false, description = "Availability as stated by the user, preserving days and hours. "
                    + "Omit to retain it, use ? if ambiguous, or cualquier horario ONLY if explicitly unrestricted.") String availability,
            @ToolParam(required = false, description = "Requested level verbatim: do not translate or equate levels. "
                    + "Omit to retain it, use ? if ambiguous, or cualquier nivel ONLY if explicitly unrestricted.") String level,
            @ToolParam(required = false, description = "Optional preference phrases verbatim. Omit to retain; empty list "
                    + "clears them. Use ? for an ambiguous preference.") List<String> preferences,
            @ToolParam(required = false, description = "True ONLY when the user explicitly starts a new search.") Boolean newSearch,
            ToolContext context) {
        var user = currentUser.currentUser();
        if (user.getStatus() != UserStatus.ACTIVO || user.getRole() != Role.PRACTICANTE
                || user.getId() == null || user.getId() <= 0) {
            return ToolOutcome.of(ToolOutcome.Status.DENIED, "Solo un practicante activo puede buscar equipos");
        }
        Object conversation = context.getContext().get(TeamSearchContext.CONVERSATION_KEY);
        if (!(conversation instanceof String conversationId)) throw new IllegalStateException("Falta el contexto de búsqueda");
        final TeamSearchCriteria criteria;
        try {
            criteria = searches.update(user.getId(), conversationId, availability, level, preferences, Boolean.TRUE.equals(newSearch));
        } catch (IllegalArgumentException exception) {
            return ToolOutcome.of(ToolOutcome.Status.INSUFFICIENT_DATA, exception.getMessage());
        }
        if (!criteria.missing().isEmpty()) {
            return new ToolOutcome(ToolOutcome.Status.INSUFFICIENT_DATA,
                    "No se consultaron grupos. Pide completar o aclarar estos criterios", criteria.missing());
        }
        var matches = service.search(criteria);
        ResponseData.from(context).setTeams(matches.stream().map(match -> new TeamMatchInfo(match.group().groupId(),
                match.group().name(), match.group().expectedLevel(), match.group().sessionSchedule(),
                match.group().maxCapacity(), match.group().activeMembers(),
                match.group().maxCapacity() != null && match.group().activeMembers() >= match.group().maxCapacity(),
                match.differences())).toList());
        if (matches.isEmpty()) return ToolOutcome.of(ToolOutcome.Status.OK, "No hay grupos elegibles; no se relajaron permisos, cupos ni membresías");
        boolean exact = matches.getFirst().differences().isEmpty();
        return ToolOutcome.of(ToolOutcome.Status.OK, exact
                ? "Las tarjetas están ordenadas por criterios verificados y luego por identificador. Explica que puede ajustar su búsqueda"
                : "No hay coincidencias completas. Son alternativas ordenadas; las tarjetas explican diferencias y datos no verificables. Invita a ajustar criterios");
    }
}
