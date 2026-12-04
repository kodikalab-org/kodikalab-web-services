package com.kodika.kodikalab.assignments;

import com.kodika.kodikalab.assignments.dto.AssignedProblemResponse;
import com.kodika.kodikalab.assignments.dto.AssignedProblemsQuery;
import com.kodika.kodikalab.assignments.dto.AssignmentBibliographyResponse;
import com.kodika.kodikalab.assignments.dto.BibliographyRequest;
import com.kodika.kodikalab.assignments.dto.CompetitionBibliographyResponse;
import com.kodika.kodikalab.common.exception.FieldValidationException;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.competitions.bibliography.ProblemBibliographyService;
import com.kodika.kodikalab.competitions.bibliography.dto.BibliographyEntry;
import com.kodika.kodikalab.competitions.competition.CompetitionService;
import com.kodika.kodikalab.competitions.competitionproblem.CompetitionProblemService;
import com.kodika.kodikalab.competitions.competitionproblem.dto.AssignmentView;
import com.kodika.kodikalab.knowledge.BibliographySearchService;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.teams.studygroup.StudyGroupService;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * US-20: bibliografía adicional de los problemas asignados. La lectura reutiliza la autorización de los problemas
 * asignados (coach responsable o practicante ACTIVO del equipo, con la clave si la competencia es privada); solo el
 * coach responsable agrega y quita enlaces.
 */
@Service
public class BibliographyService {
    static final int MIN_TITLE = 3;
    static final int MAX_TITLE = 200;
    static final int MAX_URL = 500;
    private static final String VALIDATION = "Los datos de la bibliografía deben corregirse";

    private final ProblemBibliographyService bibliography;
    private final AssignedProblemsService assignedProblems;
    private final CompetitionProblemService competitionProblems;
    private final CompetitionService competitions;
    private final StudyGroupService groups;
    private final CurrentUserResolver currentUser;
    private final BibliographySearchService library;

    public BibliographyService(ProblemBibliographyService bibliography, AssignedProblemsService assignedProblems,
                               CompetitionProblemService competitionProblems, CompetitionService competitions,
                               StudyGroupService groups, CurrentUserResolver currentUser,
                               BibliographySearchService library) {
        this.bibliography = bibliography;
        this.assignedProblems = assignedProblems;
        this.competitionProblems = competitionProblems;
        this.competitions = competitions;
        this.groups = groups;
        this.currentUser = currentUser;
        this.library = library;
    }

    public AssignmentBibliographyResponse forAssignment(Integer competitionProblemId) {
        assignedProblems.detail(competitionProblemId); // existencia, cuenta, pertenencia y clave
        return new AssignmentBibliographyResponse(competitionProblemId,
                bibliography.findByAssignmentIds(List.of(competitionProblemId)),
                currentUser.currentUser().getRole() == Role.COACH);
    }

    public CompetitionBibliographyResponse forCompetition(Integer competitionId) {
        var competition = competitions.findSummaryById(competitionId)
                .orElseThrow(() -> new NotFoundException("La competencia no existe"));
        List<Integer> assignments = assignedProblems.list(new AssignedProblemsQuery(competition.teamId(),
                        competitionId, null, null, null, null, null, null)).items().stream()
                .map(AssignedProblemResponse::competitionProblemId).toList();
        Map<Integer, List<BibliographyEntry>> byAssignment = bibliography.findByAssignmentIds(assignments).stream()
                .collect(Collectors.groupingBy(BibliographyEntry::competitionProblemId));
        return new CompetitionBibliographyResponse(competitionId, assignments.stream()
                .filter(byAssignment::containsKey)
                .map(id -> new CompetitionBibliographyResponse.Item(id, byAssignment.get(id))).toList());
    }

    public BibliographyEntry add(Integer competitionProblemId, BibliographyRequest request) {
        User coach = owner(competitionProblemId);
        if (request == null) {
            throw new FieldValidationException(VALIDATION, Map.of("body", "Debe enviar el enlace a agregar"));
        }
        Map<String, String> errors = new LinkedHashMap<>();
        String title = request.title() == null ? "" : request.title().strip();
        if (title.length() < MIN_TITLE || title.length() > MAX_TITLE) {
            errors.put("title", "El título debe tener entre " + MIN_TITLE + " y " + MAX_TITLE + " caracteres");
        }
        String url = request.url() == null ? "" : request.url().strip();
        if (!isWebLink(url)) {
            errors.put("url", "Ingresa un enlace http:// o https:// válido de hasta " + MAX_URL + " caracteres");
        }
        UUID documentId = null;
        if (request.documentId() != null && !request.documentId().isBlank()) {
            documentId = uuid(request.documentId().strip());
            if (documentId == null || library.libraryTitle(documentId.toString()).isEmpty()) {
                errors.put("documentId", "El recurso no existe en la biblioteca");
            }
        }
        if (!errors.isEmpty()) {
            throw new FieldValidationException(VALIDATION, errors);
        }
        return bibliography.add(competitionProblemId, title, url, documentId, coach.getId());
    }

    public void remove(Integer competitionProblemId, Integer entryId) {
        owner(competitionProblemId);
        if (!bibliography.remove(competitionProblemId, entryId)) {
            throw new NotFoundException("El enlace no existe en la bibliografía de este problema");
        }
    }

    private User owner(Integer competitionProblemId) {
        User coach = currentUser.currentUser();
        if (coach.getStatus() != UserStatus.ACTIVO || coach.getRole() != Role.COACH) {
            throw new ForbiddenException("Solo un coach activo puede gestionar la bibliografía");
        }
        AssignmentView view = competitionProblems.findViewById(competitionProblemId)
                .orElseThrow(() -> new NotFoundException("La asignación no existe"));
        var team = groups.findSummaryById(view.teamId())
                .orElseThrow(() -> new NotFoundException("El equipo no existe"));
        if (!coach.getId().equals(team.coachUserId())) {
            throw new ForbiddenException("No es el coach responsable de este equipo");
        }
        return coach;
    }

    /** Solo enlaces http/https absolutos, con servidor, sin espacios ni credenciales incrustadas. */
    static boolean isWebLink(String url) {
        if (url.isEmpty() || url.length() > MAX_URL
                || url.chars().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))) {
            return false;
        }
        try {
            URI uri = new URI(url);
            return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getRawUserInfo() == null;
        } catch (URISyntaxException exception) {
            return false;
        }
    }

    private static UUID uuid(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }
}
