package com.kodika.kodikalab.agent.app.tools;

import com.kodika.kodikalab.agent.app.dto.ChartData;
import com.kodika.kodikalab.agent.app.dto.ChoicesInfo;
import com.kodika.kodikalab.agent.app.dto.ProblemInfo;
import com.kodika.kodikalab.agent.app.dto.ResponseData;
import com.kodika.kodikalab.agent.app.tools.ToolOutcome.Status;
import com.kodika.kodikalab.analytics.TeamPerformanceSummaryService;
import com.kodika.kodikalab.analytics.TeamTopicReportService;
import com.kodika.kodikalab.analytics.TopicReportDataException;
import com.kodika.kodikalab.analytics.dto.TeamPerformanceSummary;
import com.kodika.kodikalab.analytics.dto.TeamPerformanceSummary.TopicInsight;
import com.kodika.kodikalab.analytics.dto.TeamTopicReportResponse;
import com.kodika.kodikalab.analytics.dto.TeamTopicReportResponse.TopicPerformance;
import com.kodika.kodikalab.common.exception.BadRequestException;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.recommendations.MemberRecommendationService;
import com.kodika.kodikalab.recommendations.ProblemRecommendation;
import com.kodika.kodikalab.recommendations.ProblemRecommendationService;
import com.kodika.kodikalab.recommendations.RecommendationCriteria;
import com.kodika.kodikalab.recommendations.RecommendationResult;
import com.kodika.kodikalab.teams.studygroup.StudyGroupService;
import com.kodika.kodikalab.teams.studygroup.dto.MyTeamResponse;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/**
 * Tools del agente {@code insights} y ejemplo de referencia para las demás:
 * <ol>
 *   <li>El modelo solo aporta datos de la conversación (aquí, el nombre del equipo). La identidad sale de la sesión.</li>
 *   <li>La tool no repite reglas de negocio ni permisos: llama al service que ya los aplica.</li>
 *   <li>Las cifras van a {@link ResponseData}; al modelo solo se le devuelve un {@link ToolOutcome}.</li>
 *   <li>Los errores esperados se devuelven como resultado, con el mensaje seguro del service.</li>
 * </ol>
 */
@Component
public class InsightTools {
    private static final int MAX_CHOICES = 10;
    private final CurrentUserResolver currentUserResolver;
    private final StudyGroupService groupService;
    private final TeamTopicReportService reportService;
    private final ProblemRecommendationService recommendationService;
    private final TeamPerformanceSummaryService summaryService;

    private final MemberRecommendationService memberService;

    public InsightTools(CurrentUserResolver currentUserResolver, StudyGroupService groupService,
                        TeamTopicReportService reportService, ProblemRecommendationService recommendationService,
                        TeamPerformanceSummaryService summaryService, MemberRecommendationService memberService) {
        this.memberService = memberService;
        this.summaryService = summaryService;
        this.currentUserResolver = currentUserResolver;
        this.groupService = groupService;
        this.reportService = reportService;
        this.recommendationService = recommendationService;
    }

    @Tool(name = "getWeakTopics", description = "Finds the topics where one of the coach's teams has the lowest "
            + "coverage. Use it when the coach asks about weaknesses or what the team should practice. The "
            + "application shows the figures in a chart, so do not state any numbers.")
    public ToolOutcome getWeakTopics(
            @ToolParam(required = false, description = "Team name exactly as the user wrote it. Omit it when the "
                    + "user did not name a team.") String teamName,
            ToolContext context) {
        return onTeam(teamName, context, teamId -> report(reportService.getReport(teamId), ResponseData.from(context)));
    }

    @Tool(name = "summarizeTeamPerformance", description = "Gets the performance summary of one of the coach's "
            + "teams, built from its real results: what is confirmed, what still needs more evidence, strengths, "
            + "topics to reinforce and what information is missing. Use it when the coach asks for a summary of the "
            + "team's performance or how prepared the team is for a contest. Write the answer ONLY from what it "
            + "returns, keeping what is confirmed apart from what needs more evidence, and state its limits.")
    public ToolOutcome summarizeTeamPerformance(
            @ToolParam(required = false, description = "Team name exactly as the user wrote it. Omit it when the "
                    + "user did not name a team.") String teamName,
            ToolContext context) {
        return onTeam(teamName, context, "Solo el coach del grupo puede consultar su resumen de desempeño",
                teamId -> summary(summaryService.getSummary(teamId)));
    }

    @Tool(name = "recommendProblems", description = "Recommends practice problems for one of the coach's teams, for "
            + "its weakest topics or for a topic the coach names. Use it when the coach asks what problems to solve "
            + "or assign. It returns candidates to choose from with selectProblems. The application shows the problems "
            + "and why they were chosen, so do not list or invent them.")
    public ToolOutcome recommendProblems(
            @ToolParam(required = false, description = "Team name exactly as the user wrote it. Omit it when the "
                    + "user did not name a team.") String teamName,
            @ToolParam(required = false, description = "Topic the user asked for. Omit it to use the weakest "
                    + "topics.") String topic,
            @ToolParam(required = false, description = "Lowest difficulty rating, only if the user asked for "
                    + "one.") Integer minDifficulty,
            @ToolParam(required = false, description = "Highest difficulty rating, only if the user asked for "
                    + "one.") Integer maxDifficulty,
            ToolContext context) {
        var criteria = new RecommendationCriteria(minDifficulty, maxDifficulty, topic);
        return onTeam(teamName, context, teamId -> recommendation(recommendationService.recommend(teamId, criteria),
                ResponseData.from(context)));
    }

    @Tool(name = "recommendForMember", description = "Recommends Codeforces problems for ONE member of the coach's "
            + "own teams, named by the coach (for example \"what do I recommend to Sergio\"). It returns candidates "
            + "to choose from with selectProblems. When several people match, the application shows buttons to choose "
            + "one. The application shows the problems and why each one was chosen, so do not list or invent them.")
    public ToolOutcome recommendForMember(
            @ToolParam(description = "The member's name exactly as the user wrote it, including a number in "
                    + "parentheses if it has one.") String memberName,
            @ToolParam(required = false, description = "Team name exactly as the user wrote it. Omit it when the "
                    + "user did not name a team.") String teamName,
            @ToolParam(required = false, description = "Topic the user asked for. Omit it for any "
                    + "topic.") String topic,
            @ToolParam(required = false, description = "Lowest difficulty rating, only if the user asked for "
                    + "one.") Integer minDifficulty,
            @ToolParam(required = false, description = "Highest difficulty rating, only if the user asked for "
                    + "one.") Integer maxDifficulty,
            ToolContext context) {
        if (!isActiveCoach(currentUserResolver.currentUser())) {
            return ToolOutcome.of(Status.DENIED, "Solo un coach activo puede pedir problemas para un integrante");
        }
        if (memberName == null || memberName.isBlank()) {
            return ToolOutcome.of(Status.INSUFFICIENT_DATA, "Falta saber el nombre del integrante");
        }
        Integer namedTeam = null;
        String namedTeamName = null;
        if (teamName != null && !teamName.isBlank()) {
            List<MyTeamResponse> own = groupService.findMyTeams();
            List<MyTeamResponse> matches = matching(own, teamName);
            if (matches.size() != 1) {
                return askForTeam(own);
            }
            namedTeam = matches.getFirst().groupId();
            namedTeamName = matches.getFirst().name();
        }
        Integer openTeam = context.getContext().get(ResponseData.TEAM_ID_KEY) instanceof Integer team ? team : null;
        var criteria = new RecommendationCriteria(minDifficulty, maxDifficulty, topic);
        MemberRecommendationService.Outcome outcome;
        try {
            outcome = memberService.recommend(memberName, namedTeam, openTeam, criteria);
        } catch (ForbiddenException | NotFoundException | BadRequestException exception) {
            return ToolOutcome.of(Status.DENIED, exception.getMessage());
        }
        ResponseData data = ResponseData.from(context);
        return switch (outcome.status()) {
            case NOT_FOUND -> ToolOutcome.of(Status.DENIED,
                    "No encontré un integrante activo con ese nombre en tus grupos");
            case AMBIGUOUS -> chooseMember(outcome.options(), namedTeamName, criteria, data);
            case FOUND -> recommendation(outcome.result(), data);
        };
    }

    /** The names only go to the screen; each button repeats the whole request for the chosen person. */
    private static ToolOutcome chooseMember(List<MemberRecommendationService.Option> found, String teamName,
                                            RecommendationCriteria criteria, ResponseData data) {
        String rest = (teamName == null ? "" : " del grupo «" + teamName + "»") + filters(criteria);
        data.setChoices(new ChoicesInfo("Elige un integrante", found.stream().limit(MAX_CHOICES)
                .map(option -> new ChoicesInfo.Option(option.label(),
                        "Grupo: " + String.join(", ", option.teams()),
                        "Recomiéndame problemas para el integrante «" + option.label() + "»" + rest))
                .toList()));
        return ToolOutcome.of(Status.INSUFFICIENT_DATA, "Varios integrantes coinciden con ese nombre: la pantalla "
                + "muestra botones para elegir. Pide que elija uno, sin listar nombres"
                + (found.size() > MAX_CHOICES ? " (si falta, que escriba el nombre completo)" : ""));
    }

    private static String filters(RecommendationCriteria criteria) {
        StringBuilder text = new StringBuilder();
        if (criteria.topic() != null && !criteria.topic().isBlank()) {
            text.append(", sobre el tema ").append(criteria.topic().strip());
        }
        Integer min = criteria.minDifficulty();
        Integer max = criteria.maxDifficulty();
        if (min != null && max != null) {
            text.append(", con dificultad entre ").append(min).append(" y ").append(max);
        } else if (min != null) {
            text.append(", con dificultad desde ").append(min);
        } else if (max != null) {
            text.append(", con dificultad hasta ").append(max);
        }
        return text.toString();
    }

    @Tool(name = "selectProblems", description = "Chooses which of the candidates returned by recommendProblems or "
            + "recommendForMember the coach sees. Call it once, after one of them, using only the candidate keys it "
            + "returned.")
    public ToolOutcome selectProblems(
            @ToolParam(description = "The chosen candidates, each with its key.") List<ProblemSelection> selections,
            ToolContext context) {
        if (!isActiveCoach(currentUserResolver.currentUser())) {
            return ToolOutcome.of(Status.DENIED, "Solo un coach activo puede elegir problemas");
        }
        return CandidateSelection.select(ResponseData.from(context), selections);
    }

    private ToolOutcome recommendation(RecommendationResult result, ResponseData data) {
        if (result.problems().isEmpty()) {
            return new ToolOutcome(Status.INSUFFICIENT_DATA, "No hay problemas que recomendar con sustento",
                    result.notices());
        }
        // Without platform results there is no report, and so nothing to chart.
        if (result.report() != null) {
            chart(result.report(), data);
        }
        List<String> details = new ArrayList<>(CandidateSelection.offer(data,
                result.problems().stream().map(InsightTools::card).toList(),
                result.candidates().stream().map(InsightTools::card).toList()));
        details.addAll(result.notices());
        return new ToolOutcome(Status.OK, "Candidatos listos en el detalle (clave | tema | dificultad | título | "
                + "fuente): elige entre ellos", details);
    }

    private static ProblemInfo card(ProblemRecommendation problem) {
        return new ProblemInfo(problem.problemId(), problem.title(), problem.url(), problem.topic(),
                problem.difficulty(), problem.reason(), problem.source().name());
    }

    private static boolean isActiveCoach(User user) {
        return user.getStatus() == UserStatus.ACTIVO && user.getRole() == Role.COACH;
    }

    /** Checks the role, finds which team is meant and turns the expected failures into outcomes. */
    private ToolOutcome onTeam(String teamName, ToolContext context, Function<Integer, ToolOutcome> action) {
        return onTeam(teamName, context, "Solo un coach activo puede consultar el reporte de temas", action);
    }

    private ToolOutcome onTeam(String teamName, ToolContext context, String deniedMessage,
                               Function<Integer, ToolOutcome> action) {
        User user = currentUserResolver.currentUser();
        if (!isActiveCoach(user)) {
            return ToolOutcome.of(Status.DENIED, deniedMessage);
        }
        Integer teamId;
        if (teamName != null && !teamName.isBlank()) {
            // A named team wins over the open one; an unknown name must never fall back to another team.
            List<MyTeamResponse> own = groupService.findMyTeams();
            List<MyTeamResponse> matches = matching(own, teamName);
            if (matches.size() != 1) {
                return askForTeam(own);
            }
            teamId = matches.getFirst().groupId();
        } else if (context.getContext().get(ResponseData.TEAM_ID_KEY) instanceof Integer openTeam) {
            teamId = openTeam;
        } else {
            return askForTeam(groupService.findMyTeams());
        }
        try {
            return action.apply(teamId);
        } catch (ForbiddenException | NotFoundException | BadRequestException exception) {
            return ToolOutcome.of(Status.DENIED, exception.getMessage());
        } catch (TopicReportDataException exception) {
            return new ToolOutcome(Status.INSUFFICIENT_DATA, exception.getMessage(),
                    List.copyOf(exception.getErrors().values()));
        }
    }

    private static ToolOutcome summary(TeamPerformanceSummary summary) {
        List<String> details = new ArrayList<>();
        var metrics = summary.metrics();
        details.add("Equipo: " + summary.teamName());
        if (summary.period() != null) {
            details.add("Periodo analizado: " + summary.period().from() + " a " + summary.period().to());
        }
        details.add("Integrantes activos: " + metrics.activeMembers() + "; problemas asignados: "
                + metrics.assignedProblems() + "; resueltos: " + metrics.solvedProblems() + "; competencias "
                + "finalizadas: " + metrics.contestsFinished());
        summary.strengths().forEach(item -> details.add("Fortaleza: " + insight(item)));
        summary.toReinforce().forEach(item -> details.add("Por reforzar: " + insight(item)));
        summary.confirmed().forEach(item -> details.add("Confirmado: " + item));
        summary.needsEvidence().forEach(item -> details.add("Requiere más evidencia: " + item));
        summary.unavailable().forEach(item -> details.add("No disponible: " + item));
        return switch (summary.status()) {
            case NO_DATA -> new ToolOutcome(Status.INSUFFICIENT_DATA, "No hay datos suficientes para resumir el "
                    + "desempeño: no saques conclusiones, di qué información falta", details);
            case LIMITED_ACTIVITY -> new ToolOutcome(Status.OK, "Actividad limitada: presenta los datos "
                    + "disponibles, advierte el alcance y separa lo confirmado de lo que requiere más evidencia",
                    details);
            case OK -> new ToolOutcome(Status.OK, "Resumen del desempeño del equipo", details);
        };
    }

    private static String insight(TopicInsight item) {
        return item.topic() + " (" + item.evidence() + ")";
    }

    private ToolOutcome report(TeamTopicReportResponse report, ResponseData data) {
        List<TopicPerformance> topics = report.topics();
        if (topics.isEmpty()) {
            return ToolOutcome.of(Status.INSUFFICIENT_DATA, "El equipo todavía no tiene temas para analizar");
        }
        chart(report, data);
        List<String> weakest = topics.stream().filter(TopicPerformance::lowestCoverage)
                .map(TopicPerformance::topicName).toList();
        return new ToolOutcome(Status.OK, "Temas con la menor cobertura del equipo", weakest);
    }

    private static void chart(TeamTopicReportResponse report, ResponseData data) {
        data.setChart(new ChartData("Cobertura por tema", "%",
                report.topics().stream().map(TopicPerformance::topicName).toList(),
                report.topics().stream().map(TopicPerformance::coveragePercentage).toList()));
    }

    private static ToolOutcome askForTeam(List<MyTeamResponse> own) {
        if (own.isEmpty()) {
            return ToolOutcome.of(Status.INSUFFICIENT_DATA, "Todavía no tienes equipos a tu cargo");
        }
        return new ToolOutcome(Status.NEEDS_TEAM, "Falta saber de cuál de estos equipos se trata",
                own.stream().map(MyTeamResponse::name).toList());
    }

    /** Exact name first (ignoring case and accents); otherwise every team whose name contains the text. */
    private static List<MyTeamResponse> matching(List<MyTeamResponse> teams, String teamName) {
        String wanted = fold(teamName);
        List<MyTeamResponse> exact = new ArrayList<>();
        List<MyTeamResponse> partial = new ArrayList<>();
        for (MyTeamResponse team : teams) {
            String name = fold(team.name());
            if (name.equals(wanted)) {
                exact.add(team);
            } else if (name.contains(wanted)) {
                partial.add(team);
            }
        }
        return exact.isEmpty() ? partial : exact;
    }

    private static String fold(String value) {
        return value == null ? "" : Normalizer.normalize(value.strip(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }
}
