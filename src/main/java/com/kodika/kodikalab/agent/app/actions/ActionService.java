package com.kodika.kodikalab.agent.app.actions;

import com.kodika.kodikalab.agent.app.context.PendingActionStore;
import com.kodika.kodikalab.agent.app.context.PendingActionStore.*;
import com.kodika.kodikalab.agent.app.dto.ActionInfo;
import com.kodika.kodikalab.agent.app.dto.AgentResponse;
import com.kodika.kodikalab.common.exception.*;
import com.kodika.kodikalab.competitions.competition.CompetitionService;
import com.kodika.kodikalab.competitions.competition.CompetitionStatus;
import com.kodika.kodikalab.competitions.officialresult.OfficialResultService;
import com.kodika.kodikalab.competitions.officialresult.OfficialResultValidationException;
import com.kodika.kodikalab.competitions.officialresult.dto.OfficialResultRequest;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.profiles.coach.CoachProfileService;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfileService;
import com.kodika.kodikalab.teams.groupmembership.GroupMembershipService;
import com.kodika.kodikalab.teams.studygroup.*;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import jakarta.validation.Validator;
import java.text.Normalizer;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ActionService {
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
        return resolve(draft);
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
        return response(entry, State.CANCELLED, "Acción cancelada. No se ejecutó ninguna operación.");
    }

    public static ActionInfo info(Entry entry) {
        return new ActionInfo(entry.id(), entry.type().name(), entry.summary(),
                OffsetDateTime.ofInstant(entry.expiresAt(), ZoneOffset.UTC), entry.state().name());
    }

    private Entry resolve(Entry draft) {
        Map<String, Object> f = draft.fields();
        return switch (draft.type()) {
            case JOIN_GROUP -> {
                String wanted = required(f, "groupName", "Indica el nombre del grupo; una recomendación sin nombre no identifica un grupo");
                var eligible = search.search(new TeamSearchCriteria("cualquier horario", "cualquier nivel", List.of()));
                var matches = eligible.stream().filter(m -> matches(wanted, m.group().name(), m.group().groupId())).toList();
                if (matches.size() != 1) throw new BadRequestException("Selecciona un único grupo elegible por su nombre y etiqueta: "
                        + eligible.stream().limit(10).map(m -> label(m.group().name(), m.group().groupId())).toList());
                var group = matches.getFirst().group();
                String effect = group.visibility() == GroupVisibility.PUBLICO ? "ingreso directo" : "solicitud PENDIENTE, sujeta a revisión del coach";
                yield ready(draft, new Join(group.groupId()), "Grupo «" + group.name() + "» (#" + group.groupId() + "): " + effect + ". No se utiliza código de invitación.");
            }
            case CREATE_GROUP -> {
                String name = required(f, "name", "Indica el nombre del grupo");
                if (!(f.get("draft") instanceof Boolean draftMode)) throw new BadRequestException("Indica si deseas guardar un borrador o publicar el grupo");
                GroupVisibility visibility;
                try { visibility = GroupVisibility.valueOf((String) f.getOrDefault("visibility", "PUBLICO")); }
                catch (IllegalArgumentException exception) { throw new BadRequestException("La visibilidad debe ser PUBLICO o PROTEGIDO"); }
                if (visibility == GroupVisibility.ARCHIVADO) throw new BadRequestException("No se puede crear un grupo ARCHIVADO");
                var request = new CreateStudyGroupRequest(name, text(f, "description"), text(f, "expectedLevel"),
                        (Integer) f.get("maxCapacity"), text(f, "sessionSchedule"), visibility, draftMode);
                validate(request);
                if (!draftMode) {
                    required(f, "expectedLevel", "Indica el nivel esperado para publicar");
                    if (request.maxCapacity() == null) throw new BadRequestException("Indica el cupo para publicar");
                }
                yield ready(draft, new Create(request), "Crear " + (draftMode ? "borrador" : "grupo publicado") + " «" + name
                        + "». Visibilidad: " + visibility + ". Nivel: " + shown(request.expectedLevel()) + ". Cupo: " + shown(request.maxCapacity())
                        + ". Horario: " + shown(request.sessionSchedule()) + ". Descripción: " + shown(request.description()));
            }
            case OFFICIAL_RESULT -> {
                String teamName = required(f, "teamName", "Indica el equipo del resultado");
                var teams = groups.findMyTeams();
                var own = teams.stream().filter(g -> matches(teamName, g.name(), g.groupId())).toList();
                if (own.size() != 1) throw new BadRequestException("Selecciona un equipo a tu cargo: "
                        + teams.stream().limit(10).map(g -> label(g.name(), g.groupId())).toList());
                String competitionName = required(f, "competitionName", "Indica el nombre de la competencia; no se elegirá una arbitrariamente");
                var availableCompetitions = competitions.listByTeam(own.getFirst().groupId()).items();
                var candidates = availableCompetitions.stream().filter(c -> matches(competitionName, c.eventName(), c.id())).toList();
                if (candidates.size() != 1) throw new BadRequestException("Selecciona una competencia de ese equipo: "
                        + availableCompetitions.stream().limit(10).map(c -> label(c.eventName(), c.id())).toList());
                var competition = candidates.getFirst();
                if (!(f.get("confirm") instanceof Boolean confirmed)) throw new BadRequestException("Indica si guardarás el resultado PENDIENTE o CONFIRMADO oficialmente");
                Integer position = (Integer) f.get("finalPosition");
                Integer solved = (Integer) f.get("solvedProblems");
                if (position != null && position <= 0) throw new BadRequestException("La posición debe ser mayor que cero");
                if (solved != null && solved < 0) throw new BadRequestException("Los problemas resueltos no pueden ser negativos");
                if (confirmed && (position == null || solved == null)) throw new BadRequestException("Para confirmar oficialmente, indica posición y problemas resueltos");
                if (confirmed && competition.status() != CompetitionStatus.FINALIZADA) throw new BadRequestException("La competencia debe estar FINALIZADA");
                try {
                    results.get(competition.id());
                    throw new ConflictException("La competencia ya tiene un resultado; esta acción solo permite registrar uno nuevo");
                } catch (NotFoundException absent) {
                    // La competencia ya fue validada por el listado autorizado.
                }
                var request = new OfficialResultRequest(position, solved, confirmed);
                yield ready(draft, new Official(competition.id(), request), "Registrar resultado " + (confirmed ? "CONFIRMADO" : "PENDIENTE")
                        + " de «" + competition.eventName() + "» (#" + competition.id() + "), equipo «" + own.getFirst().name()
                        + "». Posición: " + shown(position) + ". Problemas resueltos: " + shown(solved) + ".");
            }
        };
    }

    private void validateProposal(Entry entry) {
        // Una consulta de ausencia no debe marcar para rollback la transacción de escritura.
        Entry checked = resolve(entry);
        if (!entry.operation().equals(checked.operation()) || !entry.summary().equals(checked.summary())) {
            throw new ConflictException("Los datos de la propuesta cambiaron; prepara una nueva confirmación");
        }
    }

    private String execute(Entry entry) {
        return switch (entry.operation()) {
            case Join join -> {
                var membership = memberships.requestJoin(join.groupId(), null);
                yield "Operación completada para el grupo #" + join.groupId() + ". Estado de membresía: " + membership.getStatus() + ".";
            }
            case Create create -> {
                validate(create.request());
                var group = groups.createGroup(create.request());
                yield "Grupo «" + group.getName() + "» creado (#" + group.getId() + "). Estado: " + group.getStatus() + ".";
            }
            case Official official -> {
                var result = results.create(official.competitionId(), official.request());
                yield "Resultado registrado para la competencia #" + official.competitionId() + ". Estado: " + result.status() + ".";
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

    private static String required(Map<String, Object> fields, String key, String message) {
        String value = text(fields, key);
        if (value == null || value.isBlank() || value.equals("?")) throw new BadRequestException(message);
        return value;
    }
    private static String text(Map<String, Object> fields, String key) { return (String) fields.get(key); }
    private static String shown(Object value) { return value == null ? "no indicado" : value.toString(); }
    private static String label(String name, Integer id) { return name + " (#" + id + ")"; }
    private static boolean matches(String wanted, String name, Integer id) {
        return fold(wanted).equals(fold(name)) || fold(wanted).equals(fold(label(name, id)));
    }
    private static String fold(String value) {
        return Normalizer.normalize(value.strip(), Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(java.util.Locale.ROOT);
    }
    private static AgentResponse response(Entry entry, State state, String message) {
        ActionInfo info = new ActionInfo(entry.id(), entry.type().name(), entry.summary(), OffsetDateTime.ofInstant(entry.expiresAt(), ZoneOffset.UTC), state.name());
        return new AgentResponse(entry.conversationId(), "actions", message, null, null, null, info, null, null);
    }
}
