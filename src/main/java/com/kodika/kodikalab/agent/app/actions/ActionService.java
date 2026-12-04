package com.kodika.kodikalab.agent.app.actions;

import com.kodika.kodikalab.agent.app.context.PendingActionStore;
import com.kodika.kodikalab.agent.app.context.PendingActionStore.*;
import com.kodika.kodikalab.agent.app.dto.ActionInfo;
import com.kodika.kodikalab.agent.app.dto.AgentResponse;
import com.kodika.kodikalab.agent.app.dto.ChoicesInfo;
import com.kodika.kodikalab.common.exception.*;
import com.kodika.kodikalab.competitions.competition.CompetitionService;
import com.kodika.kodikalab.competitions.competition.CompetitionStatus;
import com.kodika.kodikalab.competitions.competition.dto.CompetitionListItem;
import com.kodika.kodikalab.competitions.officialresult.OfficialResultService;
import com.kodika.kodikalab.competitions.officialresult.OfficialResultStatus;
import com.kodika.kodikalab.competitions.officialresult.OfficialResultValidationException;
import com.kodika.kodikalab.competitions.officialresult.dto.OfficialResultRequest;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.profiles.coach.CoachProfileService;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfileService;
import com.kodika.kodikalab.teams.groupmembership.GroupMembershipService;
import com.kodika.kodikalab.teams.groupmembership.MembershipStatus;
import com.kodika.kodikalab.teams.studygroup.*;
import com.kodika.kodikalab.teams.studygroup.dto.MyTeamResponse;
import com.kodika.kodikalab.teams.studygroup.dto.StudyGroupResponse;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import jakarta.validation.Validator;
import java.text.Normalizer;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ActionService {
    private static final int MAX_OPTIONS = 10;
    private static final String CHANGED = "Los datos de la propuesta cambiaron; prepara una nueva.";
    private static final ZoneId ZONE = ZoneId.of("America/Lima");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private final CurrentUserResolver currentUser;
    private final PendingActionStore store;
    private final StudyGroupService groups;
    private final TeamSearchService search;
    private final GroupMembershipService memberships;
    private final CoachProfileService coaches;
    private final PractitionerProfileService practitioners;
    private final CompetitionService competitions;
    private final OfficialResultService results;
    private final Validator validator;
    private final TransactionTemplate transaction;

    public ActionService(CurrentUserResolver currentUser, PendingActionStore store, StudyGroupService groups,
                         TeamSearchService search, GroupMembershipService memberships, CoachProfileService coaches,
                         PractitionerProfileService practitioners, CompetitionService competitions,
                         OfficialResultService results, Validator validator, PlatformTransactionManager transactions) {
        this.currentUser = currentUser;
        this.store = store;
        this.groups = groups;
        this.search = search;
        this.memberships = memberships;
        this.coaches = coaches;
        this.practitioners = practitioners;
        this.competitions = competitions;
        this.results = results;
        this.validator = validator;
        this.transaction = new TransactionTemplate(transactions);
    }

    public Entry prepare(String conversationId, Type type, Map<String, Object> changes) {
        User user = authorize(type);
        if (changes.values().stream().anyMatch(v -> v instanceof String s && s.length() > 500)) {
            store.active(user.getId(), conversationId).filter(e -> e.state() == State.PENDING || e.state() == State.INCOMPLETE)
                    .ifPresent(e -> store.reject(user.getId(), conversationId, e.id()));
            throw new BadRequestException("Acota los datos de la acción a los límites del formulario");
        }
        Map<String, Object> supplied = new LinkedHashMap<>(changes);
        boolean reset = Boolean.TRUE.equals(supplied.remove("newAction"));
        Entry draft = store.edit(user.getId(), conversationId, type, supplied, reset);
        store.offer(draft, Map.of());
        try {
            return resolve(draft);
        } catch (SelectionRequiredException selection) {
            store.offer(draft, selection.changes());
            throw selection;
        }
    }

    /** The option of the caller's current draft whose message is exactly this text. */
    public Optional<Selection> selection(String conversationId, String message) {
        return store.selection(activeUser().getId(), conversationId, message);
    }

    public AgentResponse confirm(ActionDecisionRequest request) {
        User user = activeUser();
        Entry entry = store.claim(user.getId(), request.conversationId(), request.actionId());
        if (entry.state() == State.EXECUTED) {
            authorize(entry.type());
            return entry.result();
        }
        final AgentResponse response;
        try {
            authorize(entry.type());
            validateProposal(entry);
            // El resultado solo se conserva después de que TransactionTemplate complete el commit.
            String message = transaction.execute(status -> execute(entry));
            response = response(entry, State.EXECUTED, message);
        } catch (BadRequestException | FieldValidationException | OfficialResultValidationException | ForbiddenException | NotFoundException | ConflictException exception) {
            store.finish(entry, State.FAILED, null);
            throw exception;
        } catch (RuntimeException exception) {
            store.finish(entry, State.UNKNOWN, null);
            throw new ServiceUnavailableException("No se pudo determinar el resultado de la operación. Comprueba la plataforma antes de preparar otra; no se repetirá automáticamente");
        }
        store.finish(entry, State.EXECUTED, response);
        return response;
    }

    public AgentResponse reject(ActionDecisionRequest request) {
        User user = activeUser();
        Entry entry = store.reject(user.getId(), request.conversationId(), request.actionId());
        return response(entry, State.CANCELLED, "Cancelé la propuesta. No se hizo ningún cambio.");
    }

    public static ActionInfo info(Entry entry) {
        return new ActionInfo(entry.id(), entry.type().name(), entry.summary(),
                OffsetDateTime.ofInstant(entry.expiresAt(), ZoneOffset.UTC), entry.state().name());
    }

    private Entry resolve(Entry draft) {
        return switch (draft.type()) {
            case JOIN_GROUP -> resolveJoin(draft);
            case CREATE_GROUP -> resolveCreate(draft);
            case OFFICIAL_RESULT -> resolveOfficial(draft);
        };
    }

    private Entry resolveJoin(Entry draft) {
        var eligible = search.search(new TeamSearchCriteria("cualquier horario", "cualquier nivel", List.of()))
                .stream().map(TeamSearchService.Match::group).toList();
        if (eligible.isEmpty()) throw new BadRequestException("Ahora no hay grupos disponibles a los que puedas unirte.");
        String wanted = text(draft.fields(), "groupName");
        var matches = isBlank(wanted) ? List.<StudyGroupResponse>of()
                : eligible.stream().filter(g -> matches(wanted, g.name(), g.groupId())).toList();
        if (matches.size() != 1) {
            String message = isBlank(wanted) ? "¿A qué grupo quieres unirte? Elige uno de la lista."
                    : matches.isEmpty() ? "No encontré un grupo disponible con ese nombre. Elige uno de la lista."
                    : "Hay varios grupos con ese nombre. Elige a cuál quieres unirte.";
            throw selection(message, "Elige un grupo", matches.isEmpty() ? eligible : matches,
                    StudyGroupResponse::name, ActionService::details,
                    (g, label) -> "Quiero unirme al grupo «" + label + "»",
                    g -> Map.of("groupName", reference(g.name(), g.groupId())));
        }
        var group = matches.getFirst();
        String effect = group.visibility() == GroupVisibility.PUBLICO
                ? "Entrarás directamente."
                : "Se enviará una solicitud que el coach debe aprobar.";
        return ready(draft, new Join(group.groupId()), "Unirte al grupo «" + group.name() + "»"
                + parenthesis(joined(level(group.expectedLevel()), schedule(group.sessionSchedule()))) + ". " + effect);
    }

    private Entry resolveCreate(Entry draft) {
        Map<String, Object> f = draft.fields();
        String name = text(f, "name");
        if (!(f.get("draft") instanceof Boolean draftMode)) {
            List<String> missing = missingGroupData(f);
            throw modeSelection(missing.size() == 1 ? "¿Quieres guardar el grupo como borrador o publicarlo?"
                    : askTogether(missing));
        }
        if (isBlank(name)) {
            List<String> missing = missingGroupData(f);
            throw new BadRequestException(missing.size() == 1 ? "¿Qué nombre tendrá el grupo?" : askTogether(missing));
        }
        GroupVisibility visibility;
        try { visibility = GroupVisibility.valueOf((String) f.getOrDefault("visibility", "PUBLICO")); }
        catch (IllegalArgumentException exception) { throw new BadRequestException("La visibilidad debe ser pública o protegida."); }
        if (visibility == GroupVisibility.ARCHIVADO) throw new BadRequestException("No se puede crear un grupo archivado.");
        var request = new CreateStudyGroupRequest(name, text(f, "description"), text(f, "expectedLevel"),
                (Integer) f.get("maxCapacity"), text(f, "sessionSchedule"), visibility, draftMode);
        validate(request);
        List<String> missing = missingGroupData(f);
        if (missing.size() > 1) throw new BadRequestException(askTogether(missing));
        if (!missing.isEmpty()) {
            throw new BadRequestException(isBlank(request.expectedLevel())
                    ? "Indica el nivel esperado para publicar el grupo." : "Indica el cupo para publicar el grupo.");
        }
        return ready(draft, new Create(request), (draftMode ? "Guardar como borrador" : "Publicar") + " el grupo «" + name
                + "». Ingreso: " + (visibility == GroupVisibility.PUBLICO ? "directo" : "con aprobación del coach")
                + ". Nivel: " + shown(request.expectedLevel()) + ". Cupo: " + shown(request.maxCapacity())
                + ". Horario: " + shown(request.sessionSchedule()) + ". Descripción: " + shown(request.description()) + ".");
    }

    /** Todo lo que todavía falta para crear el grupo, para pedirlo de una sola vez. */
    private static List<String> missingGroupData(Map<String, Object> fields) {
        Boolean draftMode = fields.get("draft") instanceof Boolean mode ? mode : null;
        List<String> missing = new ArrayList<>();
        if (isBlank(text(fields, "name"))) missing.add("el nombre");
        if (draftMode == null) missing.add("si lo guardo como borrador o lo publico");
        if (!Boolean.TRUE.equals(draftMode)) {
            String condition = draftMode == null ? " (solo si lo publico)" : "";
            if (isBlank(text(fields, "expectedLevel"))) missing.add("el nivel esperado" + condition);
            if (fields.get("maxCapacity") == null) missing.add("el cupo" + condition);
        }
        return missing;
    }

    private static String askTogether(List<String> missing) {
        return "Para preparar el grupo, indícame en un solo mensaje: " + String.join("; ", missing) + ".";
    }

    private static SelectionRequiredException modeSelection(String message) {
        return selection(message, "¿Cómo guardo el grupo?",
                List.of(true, false), mode -> mode ? "Borrador" : "Publicar",
                mode -> mode ? "Solo tú lo ves y puedes completarlo después" : "Queda visible; requiere nivel y cupo",
                (mode, label) -> mode ? "Guardar el grupo como borrador" : "Publicar el grupo",
                mode -> Map.of("draft", mode));
    }

    private Entry resolveOfficial(Entry draft) {
        Map<String, Object> f = draft.fields();
        var teams = groups.findMyTeams();
        if (teams.isEmpty()) throw new BadRequestException("Todavía no tienes equipos a tu cargo.");
        String teamName = text(f, "teamName");
        var own = isBlank(teamName) ? List.<MyTeamResponse>of()
                : teams.stream().filter(g -> matches(teamName, g.name(), g.groupId())).toList();
        if (own.size() != 1) {
            throw selection(isBlank(teamName) ? "¿De qué equipo es el resultado?"
                            : "No pude identificar un único equipo con ese nombre. Elige uno de la lista.",
                    "Elige el equipo", own.isEmpty() ? teams : own, MyTeamResponse::name, ActionService::details,
                    (g, label) -> "El resultado es del equipo «" + label + "»",
                    g -> Map.of("teamName", reference(g.name(), g.groupId())));
        }
        var team = own.getFirst();
        var available = competitions.listByTeam(team.groupId()).items();
        if (available.isEmpty()) {
            throw new BadRequestException("El equipo «" + team.name() + "» todavía no tiene competencias.");
        }
        String competitionName = text(f, "competitionName");
        var candidates = isBlank(competitionName) ? List.<CompetitionListItem>of()
                : available.stream().filter(c -> matches(competitionName, c.eventName(), c.id())).toList();
        if (candidates.size() != 1) {
            throw selection(isBlank(competitionName) ? "¿De qué competencia es el resultado?"
                            : "No pude identificar una única competencia con ese nombre. Elige una de la lista.",
                    "Elige la competencia", candidates.isEmpty() ? available : candidates,
                    CompetitionListItem::eventName, ActionService::details,
                    (c, label) -> "La competencia es «" + label + "»",
                    c -> Map.of("competitionName", reference(c.eventName(), c.id())));
        }
        var competition = candidates.getFirst();
        boolean finished = competition.status() == CompetitionStatus.FINALIZADA;
        if (!(f.get("confirm") instanceof Boolean confirmed)) {
            throw selection(finished ? "¿Guardo el resultado como pendiente o lo confirmo oficialmente?"
                            : "La competencia aún no finaliza, así que el resultado solo puede quedar pendiente.",
                    "¿Cómo guardo el resultado?", finished ? List.of(false, true) : List.of(false),
                    mode -> mode ? "Confirmado" : "Pendiente",
                    mode -> mode ? "Resultado oficial; requiere posición y problemas resueltos"
                            : "Se guarda sin publicarlo como oficial",
                    (mode, label) -> mode ? "Confirmar oficialmente el resultado" : "Guardar el resultado como pendiente",
                    mode -> Map.of("confirm", mode));
        }
        Integer position = (Integer) f.get("finalPosition");
        Integer solved = (Integer) f.get("solvedProblems");
        if (position != null && position <= 0) throw new BadRequestException("La posición debe ser mayor que cero.");
        if (solved != null && solved < 0) throw new BadRequestException("Los problemas resueltos no pueden ser negativos.");
        if (confirmed && (position == null || solved == null)) {
            throw new BadRequestException("Para confirmar oficialmente, indica la posición y los problemas resueltos.");
        }
        if (confirmed && !finished) {
            throw new BadRequestException("Solo se puede confirmar un resultado cuando la competencia ha finalizado.");
        }
        try {
            results.get(competition.id());
            throw new ConflictException("La competencia ya tiene un resultado; desde aquí solo se puede registrar uno nuevo.");
        } catch (NotFoundException absent) {
            // La competencia ya fue validada por el listado autorizado.
        }
        var request = new OfficialResultRequest(position, solved, confirmed);
        return ready(draft, new Official(competition.id(), request), "Registrar el resultado "
                + (confirmed ? "confirmado" : "pendiente") + " de «" + competition.eventName() + "»"
                + parenthesis(date(competition.startsAt())) + " para el equipo «" + team.name()
                + "». Posición: " + shown(position) + ". Problemas resueltos: " + shown(solved) + ".");
    }

    /** Builds the options. Repeated names get a visible number so every label, and so every message, is unique. */
    private static <T> SelectionRequiredException selection(String message, String prompt, List<T> items,
            Function<T, String> name, Function<T, String> detail, BiFunction<T, String, String> chatMessage,
            Function<T, Map<String, Object>> changes) {
        var offered = items.stream().limit(MAX_OPTIONS).toList();
        Map<String, Long> repeated = offered.stream()
                .collect(Collectors.groupingBy(item -> fold(name.apply(item)), Collectors.counting()));
        Map<String, Integer> numbers = new HashMap<>();
        Set<String> used = new HashSet<>();
        List<ChoicesInfo.Option> options = new ArrayList<>();
        Map<String, Map<String, Object>> data = new LinkedHashMap<>();
        for (T item : offered) {
            String base = name.apply(item);
            String key = fold(base);
            String label = repeated.get(key) > 1 ? base + " (" + numbers.merge(key, 1, Integer::sum) + ")" : base;
            while (!used.add(fold(label))) label = base + " (" + numbers.merge(key, 1, Integer::sum) + ")";
            String sent = chatMessage.apply(item, label);
            options.add(new ChoicesInfo.Option(label, detail.apply(item), sent));
            data.put(sent, changes.apply(item));
        }
        String more = items.size() > MAX_OPTIONS
                ? " Muestro " + MAX_OPTIONS + " opciones; si falta la tuya, escribe su nombre exacto." : "";
        return new SelectionRequiredException(message + more, new ChoicesInfo(prompt, options), data);
    }

    private static String details(StudyGroupResponse group) {
        return joined(level(group.expectedLevel()), schedule(group.sessionSchedule()),
                group.visibility() == GroupVisibility.PUBLICO ? "Ingreso directo" : "Requiere aprobación",
                group.maxCapacity() == null ? null : group.activeMembers() + "/" + group.maxCapacity() + " miembros");
    }

    private static String details(MyTeamResponse team) {
        String status = team.status() == null ? null : switch (team.status()) {
            case BORRADOR -> "Borrador";
            case ACTIVO -> "Activo";
            case ARCHIVADO -> "Archivado";
        };
        return joined(level(team.expectedLevel()), schedule(team.sessionSchedule()), status,
                team.activeMembers() == null || team.maxCapacity() == null ? null
                        : team.activeMembers() + "/" + team.maxCapacity() + " miembros");
    }

    private static String details(CompetitionListItem competition) {
        String status = competition.status() == null ? null : switch (competition.status()) {
            case PROGRAMADA -> "Programada";
            case EN_CURSO -> "En curso";
            case FINALIZADA -> "Finalizada";
        };
        return joined(status, date(competition.startsAt()));
    }

    private static String level(String level) { return isBlank(level) ? null : "Nivel: " + level; }
    private static String schedule(String schedule) { return isBlank(schedule) ? null : "Horario: " + schedule; }
    private static String date(OffsetDateTime date) { return date == null ? null : DATE.format(date.atZoneSameInstant(ZONE)); }
    private static String parenthesis(String text) { return text == null ? "" : " (" + text + ")"; }
    private static String joined(String... parts) {
        String text = Arrays.stream(parts).filter(Objects::nonNull).collect(Collectors.joining(" · "));
        return text.isEmpty() ? null : text;
    }

    private void validateProposal(Entry entry) {
        // Una consulta de ausencia no debe marcar para rollback la transacción de escritura.
        Entry checked;
        try {
            checked = resolve(entry);
        } catch (SelectionRequiredException noLongerUnique) {
            throw new BadRequestException(CHANGED);
        }
        if (!entry.operation().equals(checked.operation()) || !entry.summary().equals(checked.summary())) {
            throw new ConflictException(CHANGED);
        }
    }

    private String execute(Entry entry) {
        return switch (entry.operation()) {
            case Join join -> {
                var membership = memberships.requestJoin(join.groupId(), null);
                yield membership.getStatus() == MembershipStatus.ACTIVO
                        ? "¡Listo! Ya eres integrante del grupo."
                        : "¡Listo! Enviamos tu solicitud; el coach del grupo debe aprobarla.";
            }
            case Create create -> {
                validate(create.request());
                groups.createGroup(create.request());
                yield "¡Listo! " + (create.request().draft() ? "Guardé el borrador del grupo «" : "Publiqué el grupo «")
                        + create.request().name() + "».";
            }
            case Official official -> {
                var result = results.create(official.competitionId(), official.request());
                yield result.status() == OfficialResultStatus.CONFIRMADO
                        ? "¡Listo! El resultado quedó confirmado oficialmente."
                        : "¡Listo! El resultado quedó guardado como pendiente.";
            }
        };
    }

    private Entry ready(Entry draft, Operation operation, String summary) {
        if (draft.state() != State.EXECUTING) return store.ready(draft, operation, summary);
        return new Entry(draft.id(), draft.userId(), draft.conversationId(), draft.type(), draft.fields(), operation,
                summary, draft.createdAt(), draft.expiresAt(), draft.state(), null);
    }

    private User authorize(Type type) {
        User user = activeUser();
        Role expected = type == Type.JOIN_GROUP ? Role.PRACTICANTE : Role.COACH;
        if (user.getRole() != expected) throw new ForbiddenException("Tu rol no permite esta acción");
        if (expected == Role.COACH) coaches.requireCoachProfile(user.getId());
        else practitioners.requirePractitionerProfile(user.getId());
        return user;
    }

    private User activeUser() {
        User user = currentUser.currentUser();
        if (user.getStatus() != UserStatus.ACTIVO) throw new ForbiddenException("La cuenta no está activa");
        return user;
    }

    private void validate(Object request) {
        Map<String, String> errors = new LinkedHashMap<>();
        validator.validate(request).forEach(v -> errors.putIfAbsent(v.getPropertyPath().toString(), v.getMessage()));
        if (!errors.isEmpty()) throw new FieldValidationException("Corrige los datos de la propuesta", errors);
    }

    private static boolean isBlank(String value) { return value == null || value.isBlank() || value.equals("?"); }
    private static String text(Map<String, Object> fields, String key) { return (String) fields.get(key); }
    private static String shown(Object value) { return value == null ? "no indicado" : value.toString(); }
    /** Internal form that identifies one record among repeated names. It is never shown to the person. */
    private static String reference(String name, Integer id) { return name + " (#" + id + ")"; }
    private static boolean matches(String wanted, String name, Integer id) {
        return fold(wanted).equals(fold(name)) || fold(wanted).equals(fold(reference(name, id)));
    }
    private static String fold(String value) {
        return Normalizer.normalize(value.strip(), Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(java.util.Locale.ROOT);
    }
    private static AgentResponse response(Entry entry, State state, String message) {
        ActionInfo info = new ActionInfo(entry.id(), entry.type().name(), entry.summary(), OffsetDateTime.ofInstant(entry.expiresAt(), ZoneOffset.UTC), state.name());
        return new AgentResponse(entry.conversationId(), "actions", message, null, null, null, info, null, null, null);
    }
}
