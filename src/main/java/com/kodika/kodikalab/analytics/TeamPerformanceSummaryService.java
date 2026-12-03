package com.kodika.kodikalab.analytics;

import com.kodika.kodikalab.analytics.dto.TeamPerformanceSummary;
import com.kodika.kodikalab.analytics.dto.TeamPerformanceSummary.LastContest;
import com.kodika.kodikalab.analytics.dto.TeamPerformanceSummary.Metrics;
import com.kodika.kodikalab.analytics.dto.TeamPerformanceSummary.Period;
import com.kodika.kodikalab.analytics.dto.TeamPerformanceSummary.Status;
import com.kodika.kodikalab.analytics.dto.TeamPerformanceSummary.TopicInsight;
import com.kodika.kodikalab.analytics.dto.TeamRankingResponse;
import com.kodika.kodikalab.analytics.dto.TeamTopicReportResponse;
import com.kodika.kodikalab.analytics.dto.TeamTopicReportResponse.TopicPerformance;
import com.kodika.kodikalab.common.exception.BadRequestException;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.competitions.competition.CompetitionService;
import com.kodika.kodikalab.competitions.competition.CompetitionStatus;
import com.kodika.kodikalab.competitions.competition.dto.CompetitionListItem;
import com.kodika.kodikalab.competitions.competitionproblem.CompetitionProblemService;
import com.kodika.kodikalab.competitions.competitionproblem.dto.TeamAssignedProblem;
import com.kodika.kodikalab.competitions.officialresult.OfficialResultService;
import com.kodika.kodikalab.competitions.officialresult.dto.OfficialResultResponse;
import com.kodika.kodikalab.competitions.problemresolution.ProblemResolutionService;
import com.kodika.kodikalab.competitions.problemresolution.Verdict;
import com.kodika.kodikalab.competitions.problemresolution.dto.TeamResolutionData;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.teams.groupmembership.GroupMembershipService;
import com.kodika.kodikalab.teams.groupmembership.MembershipStatus;
import com.kodika.kodikalab.teams.groupmembership.dto.GroupMemberData;
import com.kodika.kodikalab.teams.studygroup.StudyGroupService;
import com.kodika.kodikalab.teams.studygroup.dto.MyTeamResponse;
import com.kodika.kodikalab.teams.studygroup.dto.StudyGroupSummary;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * US-17: resumen del desempeño de un equipo para su coach responsable. Es de solo lectura y reutiliza los servicios
 * existentes (clasificación, reporte por tema, competencias, resultados oficiales). Solo cuenta lo ocurrido en
 * competencias {@code FINALIZADA}, igual que el reporte de temas.
 *
 * <h3>Umbrales de evidencia</h3>
 * <ul>
 *   <li>{@link #MIN_FINISHED_CONTESTS}: competencias finalizadas necesarias para valorar la preparación global.</li>
 *   <li>{@link #MIN_ASSIGNED_PROBLEMS}: problemas asignados (distintos) necesarios para valorar la preparación
 *       global.</li>
 *   <li>{@link #MIN_TOPIC_PROBLEMS}: problemas de un tema necesarios para confirmar su fortaleza o debilidad; los temas con menos solo aparecen
 *       en {@code needsEvidence}, nunca en strengths/toReinforce.</li>
 *   <li>{@link #STRONG_COVERAGE} / {@link #WEAK_COVERAGE}: cobertura (%) desde la que un tema es fortaleza y bajo la
 *       que hay que reforzarlo; entre ambas no se concluye nada.</li>
 * </ul>
 * Estado {@code NO_DATA}: sin integrantes activos, sin problemas asignados en competencias finalizadas o sin
 * resoluciones definitivas; no se emite ninguna conclusión. {@code LIMITED_ACTIVITY}: hay datos pero por debajo de
 * los umbrales globales, o falta el reporte por tema. Si no, {@code OK}.
 */
@Service
public class TeamPerformanceSummaryService {
    public static final int MIN_FINISHED_CONTESTS = 2;
    public static final int MIN_ASSIGNED_PROBLEMS = 5;
    public static final int MIN_TOPIC_PROBLEMS = 3;
    public static final int STRONG_COVERAGE = 70;
    public static final int WEAK_COVERAGE = 50;

    private final CurrentUserResolver currentUserResolver;
    private final StudyGroupService groupService;
    private final GroupMembershipService membershipService;
    private final CompetitionProblemService assignmentService;
    private final ProblemResolutionService resolutionService;
    private final CompetitionService competitionService;
    private final OfficialResultService officialResultService;
    private final TeamRankingService rankingService;
    private final TeamTopicReportService topicReportService;
    private final Clock clock;

    @Autowired
    public TeamPerformanceSummaryService(CurrentUserResolver currentUserResolver, StudyGroupService groupService,
                                         GroupMembershipService membershipService,
                                         CompetitionProblemService assignmentService,
                                         ProblemResolutionService resolutionService,
                                         CompetitionService competitionService,
                                         OfficialResultService officialResultService,
                                         TeamRankingService rankingService, TeamTopicReportService topicReportService) {
        this(currentUserResolver, groupService, membershipService, assignmentService, resolutionService,
                competitionService, officialResultService, rankingService, topicReportService, Clock.systemUTC());
    }

    TeamPerformanceSummaryService(CurrentUserResolver currentUserResolver, StudyGroupService groupService,
                                  GroupMembershipService membershipService, CompetitionProblemService assignmentService,
                                  ProblemResolutionService resolutionService, CompetitionService competitionService,
                                  OfficialResultService officialResultService, TeamRankingService rankingService,
                                  TeamTopicReportService topicReportService, Clock clock) {
        this.currentUserResolver = currentUserResolver;
        this.groupService = groupService;
        this.membershipService = membershipService;
        this.assignmentService = assignmentService;
        this.resolutionService = resolutionService;
        this.competitionService = competitionService;
        this.officialResultService = officialResultService;
        this.rankingService = rankingService;
        this.topicReportService = topicReportService;
        this.clock = clock;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TeamPerformanceSummary getSummary(Integer teamId) {
        User coach = currentUserResolver.currentUser();
        if (coach.getStatus() != UserStatus.ACTIVO || coach.getRole() != Role.COACH) {
            throw new ForbiddenException("Solo un coach activo puede consultar el resumen del equipo");
        }
        if (teamId == null || teamId <= 0) {
            throw new BadRequestException("El identificador del equipo debe ser un entero positivo");
        }
        StudyGroupSummary team = groupService.findSummaryById(teamId)
                .orElseThrow(() -> new NotFoundException("El equipo no existe"));
        if (team.coachUserId() == null || !team.coachUserId().equals(coach.getId())) {
            throw new ForbiddenException("No tiene autorización para consultar el resumen de este equipo");
        }
        String teamName = groupService.findMyTeams().stream().filter(t -> teamId.equals(t.groupId()))
                .map(MyTeamResponse::name).findFirst().orElse(null);

        List<String> unavailable = new ArrayList<>();
        List<GroupMemberData> members = membershipService.findMembersByTeamId(teamId);
        Set<Integer> activeMemberships = members.stream().filter(m -> m != null && m.status() == MembershipStatus.ACTIVO)
                .map(GroupMemberData::membershipId).collect(Collectors.toSet());

        Set<Integer> finishedAssignments = new HashSet<>();
        Set<Integer> finishedProblems = new HashSet<>();
        for (TeamAssignedProblem a : assignmentService.findAssignedProblemsByTeamId(teamId)) {
            if (a != null && a.status() == CompetitionStatus.FINALIZADA) {
                finishedAssignments.add(a.competitionProblemId());
                finishedProblems.add(a.problemId());
            }
        }
        Set<Integer> solved = new HashSet<>();
        int definitive = 0;
        int pending = 0;
        for (TeamResolutionData r : resolutionService.findResolutionsByTeamId(teamId)) {
            if (r == null || !activeMemberships.contains(r.membershipId())
                    || !finishedAssignments.contains(r.competitionProblemId())) {
                continue;
            }
            if (r.verdict() == Verdict.PENDIENTE) {
                pending++;
                continue;
            }
            definitive++;
            if (r.verdict() == Verdict.ACCEPTED) {
                solved.add(r.problemId());
            }
        }

        List<CompetitionListItem> finished = competitionService.listByTeam(teamId).items().stream()
                .filter(c -> c.status() == CompetitionStatus.FINALIZADA).toList();
        CompetitionListItem last = finished.stream().filter(c -> c.endsAt() != null)
                .max(Comparator.comparing(CompetitionListItem::endsAt)).orElse(null);
        Period period = period(finished);

        int assigned = finishedProblems.size();
        BigDecimal rate = assigned == 0 ? null : BigDecimal.valueOf(solved.size() * 100L)
                .divide(BigDecimal.valueOf(assigned), 2, RoundingMode.HALF_UP);
        Integer bestPosition = last == null ? null : officialPosition(teamId, last.id());
        Metrics metrics = new Metrics(activeMemberships.size(), assigned, solved.size(), rate, finished.size(),
                last == null ? null : new LastContest(last.eventName(), last.endsAt(), bestPosition));
        OffsetDateTime now = OffsetDateTime.now(clock);

        if (activeMemberships.isEmpty() || assigned == 0 || definitive == 0) {
            if (activeMemberships.isEmpty()) {
                unavailable.add("Integrantes activos del equipo");
            }
            if (assigned == 0) {
                unavailable.add("Problemas asignados en competencias finalizadas");
            }
            if (definitive == 0 && !activeMemberships.isEmpty() && assigned > 0) {
                unavailable.add(pending > 0
                        ? "Resoluciones definitivas de los integrantes (hay " + pending + " pendientes de verificación)"
                        : "Resoluciones registradas por los integrantes en competencias finalizadas");
            }
            return new TeamPerformanceSummary(teamId, teamName, now, period, Status.NO_DATA, metrics, List.of(),
                    List.of(), List.of(), List.of(), unavailable);
        }

        List<String> confirmed = new ArrayList<>();
        List<String> needsEvidence = new ArrayList<>();
        List<TopicInsight> strengths = new ArrayList<>();
        List<TopicInsight> toReinforce = new ArrayList<>();

        confirmed.add("El equipo resolvió " + solved.size() + " de " + assigned
                + " problemas asignados en competencias finalizadas (" + rate.stripTrailingZeros().toPlainString()
                + "%)");
        if (last != null && bestPosition != null) {
            confirmed.add("En la última competencia finalizada («" + last.eventName()
                    + "») el resultado oficial confirmado fue la posición " + bestPosition);
        } else if (last != null) {
            unavailable.add("Resultado oficial confirmado de la última competencia («" + last.eventName() + "»)");
        }
        if (pending > 0) {
            needsEvidence.add("Hay " + pending + " resoluciones pendientes de verificación que aún no cuentan");
        }

        participation(teamId, activeMemberships.size(), confirmed, unavailable);
        topics(teamId, strengths, toReinforce, confirmed, needsEvidence, unavailable);

        boolean topicsMissing = unavailable.stream().anyMatch(u -> u.startsWith("Reporte por tema"));
        boolean limited = finished.size() < MIN_FINISHED_CONTESTS || assigned < MIN_ASSIGNED_PROBLEMS || topicsMissing;
        if (finished.size() < MIN_FINISHED_CONTESTS) {
            needsEvidence.add(0, "Solo hay " + finished.size() + " competencia(s) finalizada(s); se necesitan al menos "
                    + MIN_FINISHED_CONTESTS + " para valorar la preparación del equipo");
        }
        if (assigned < MIN_ASSIGNED_PROBLEMS) {
            needsEvidence.add(Math.min(1, needsEvidence.size()), "Solo hay " + assigned
                    + " problema(s) asignado(s) en competencias finalizadas; se necesitan al menos "
                    + MIN_ASSIGNED_PROBLEMS + " para valorar el nivel general");
        }
        return new TeamPerformanceSummary(teamId, teamName, now, period, limited ? Status.LIMITED_ACTIVITY : Status.OK,
                metrics, strengths, toReinforce, confirmed, needsEvidence, unavailable);
    }

    private void participation(Integer teamId, int active, List<String> confirmed, List<String> unavailable) {
        try {
            TeamRankingResponse ranking = rankingService.getRanking(teamId);
            if (ranking.status() == TeamRankingResponse.Status.CALCULATED) {
                long participating = ranking.members().stream().filter(m -> m.acceptedProblems() > 0).count();
                confirmed.add(participating + " de " + active + " integrantes activos tienen al menos un problema "
                        + "aceptado");
            }
        } catch (RankingDataException exception) {
            unavailable.add("Clasificación del equipo: " + exception.getMessage());
        }
    }

    private void topics(Integer teamId, List<TopicInsight> strengths, List<TopicInsight> toReinforce,
                        List<String> confirmed, List<String> needsEvidence, List<String> unavailable) {
        TeamTopicReportResponse report;
        try {
            report = topicReportService.getReport(teamId);
        } catch (TopicReportDataException exception) {
            unavailable.add("Reporte por tema: " + exception.getMessage());
            return;
        }
        for (TopicPerformance topic : report.topics()) {
            boolean enough = topic.assignedProblems() >= MIN_TOPIC_PROBLEMS;
            BigDecimal coverage = topic.coveragePercentage();
            String figures = "cobertura " + coverage.stripTrailingZeros().toPlainString() + "% ("
                    + topic.solvedProblems() + " de " + topic.assignedProblems() + " problemas resueltos)";
            boolean strong = coverage.compareTo(BigDecimal.valueOf(STRONG_COVERAGE)) >= 0;
            boolean weak = coverage.compareTo(BigDecimal.valueOf(WEAK_COVERAGE)) < 0;
            if (!strong && !weak) {
                continue;
            }
            if (enough) {
                (strong ? strengths : toReinforce).add(new TopicInsight(topic.topicName(), figures));
                confirmed.add(topic.topicName() + ": " + (strong ? "buen desempeño" : "por reforzar") + ", "
                        + figures);
            } else {
                // Con poca evidencia solo se menciona como posible tendencia, nunca como fortaleza o debilidad.
                needsEvidence.add(topic.topicName() + ": " + topic.solvedProblems() + " de "
                        + topic.assignedProblems() + " resueltos, " + (strong ? "posible fortaleza"
                        : "posible tema por reforzar") + " con poca evidencia (se necesitan al menos "
                        + MIN_TOPIC_PROBLEMS + " problemas del tema para confirmarlo)");
            }
        }
        if (report.pendingResolutions() > 0) {
            needsEvidence.add("El reporte por tema excluye " + report.pendingResolutions()
                    + " resolución(es) pendiente(s) de verificación");
        }
    }

    private Integer officialPosition(Integer teamId, Integer competitionId) {
        return officialResultService.history(teamId).stream()
                .filter(r -> competitionId.equals(r.competitionId())).map(OfficialResultResponse::finalPosition)
                .filter(p -> p != null).findFirst().orElse(null);
    }

    private static Period period(List<CompetitionListItem> finished) {
        OffsetDateTime from = finished.stream().map(CompetitionListItem::startsAt).filter(d -> d != null)
                .min(Comparator.naturalOrder()).orElse(null);
        OffsetDateTime to = finished.stream().map(CompetitionListItem::endsAt).filter(d -> d != null)
                .max(Comparator.naturalOrder()).orElse(null);
        return from == null && to == null ? null : new Period(from, to);
    }
}
