package com.kodika.kodikalab.recommendations;

import com.kodika.kodikalab.analytics.TeamTopicReportService;
import com.kodika.kodikalab.analytics.TopicReportDataException;
import com.kodika.kodikalab.analytics.dto.TeamTopicReportResponse;
import com.kodika.kodikalab.analytics.dto.TeamTopicReportResponse.TopicPerformance;
import com.kodika.kodikalab.common.exception.BadRequestException;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.competitions.competitionproblem.CompetitionProblemService;
import com.kodika.kodikalab.competitions.competitionproblem.dto.TeamAssignedProblem;
import com.kodika.kodikalab.competitions.problemresolution.ProblemResolutionService;
import com.kodika.kodikalab.competitions.problemresolution.Verdict;
import com.kodika.kodikalab.competitions.problemresolution.dto.TeamResolutionData;
import com.kodika.kodikalab.problems.codeforces.CodeforcesProblemCatalog;
import com.kodika.kodikalab.problems.problem.ProblemService;
import com.kodika.kodikalab.problems.problem.SourcePlatform;
import com.kodika.kodikalab.problems.problem.dto.ProblemPageResponse;
import com.kodika.kodikalab.problems.problem.dto.ProblemResponse;
import com.kodika.kodikalab.problems.problem.dto.ProblemSearch;
import com.kodika.kodikalab.problems.problem.dto.ProblemSummary;
import com.kodika.kodikalab.profiles.practitioner.PractitionerLevel;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfileService;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesProblem;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesUnavailableException;
import com.kodika.kodikalab.recommendations.ProblemRecommendation.Source;
import com.kodika.kodikalab.teams.groupmembership.GroupMembershipService;
import com.kodika.kodikalab.teams.groupmembership.MembershipStatus;
import com.kodika.kodikalab.teams.studygroup.StudyGroupService;
import com.kodika.kodikalab.teams.studygroup.dto.MyTeamResponse;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * US-16: propone problemas para los temas con menor cobertura de un equipo. El permiso y la suficiencia de datos los
 * comprueba {@link TeamTopicReportService}, que se consulta primero. Cuando la plataforma todavía no tiene resultados
 * del equipo, o no tiene actividad en el tema pedido, las propuestas salen de Codeforces y los avisos lo dicen.
 * <p>
 * No es transaccional a propósito: no debe retener una conexión mientras se descarga el problemset de Codeforces.
 */
@Service
public class ProblemRecommendationService {
    static final int MAX_TOPICS = 5;
    static final int PER_TOPIC = 3;
    /** Entre cuántos problemas, como máximo, se puede elegir. */
    static final int MAX_CANDIDATES = MAX_TOPICS * PER_TOPIC;
    /** Cuánto por encima de la dificultad típica del equipo se sigue considerando compatible. */
    static final int STRETCH = 300;
    private static final int PAGE_SIZE = 100;
    private static final int MAX_PAGES = 10;
    /** Report errors that only mean the platform has no results of the team yet; any other one is a data problem. */
    private static final Set<String> NO_HISTORY = Set.of("members", "assignments", "resolutions");
    /** Sin tope de dificultad, los candidatos salen de este múltiplo de lo pedido entre los más fáciles. */
    private static final int OPEN_POOL = 3;
    /** Candidatos de Codeforces que se contrastan con el catálogo por tema. */
    private static final int CODEFORCES_CANDIDATES = 100;
    private static final int MAX_RATING = 10_000;
    private static final String EXCLUDED_SOLVED =
            "Dejé fuera problemas que ya resolvió la mitad o más de los integrantes revisados";

    private final TeamTopicReportService reportService;
    private final CompetitionProblemService assignmentService;
    private final ProblemResolutionService resolutionService;
    private final ProblemService problemService;
    private final CodeforcesProblemCatalog codeforcesCatalog;
    private final TeamSolvedService teamSolvedService;
    private final CandidateSampler sampler;
    private final StudyGroupService groupService;
    private final GroupMembershipService membershipService;
    private final PractitionerProfileService profiles;
    private final CodeforcesSuggestions suggestions;

    public ProblemRecommendationService(TeamTopicReportService reportService,
                                        CompetitionProblemService assignmentService,
                                        ProblemResolutionService resolutionService, ProblemService problemService,
                                        CodeforcesProblemCatalog codeforcesCatalog,
                                        TeamSolvedService teamSolvedService, CandidateSampler sampler,
                                        StudyGroupService groupService, GroupMembershipService membershipService,
                                        PractitionerProfileService profiles) {
        this.reportService = reportService;
        this.assignmentService = assignmentService;
        this.resolutionService = resolutionService;
        this.problemService = problemService;
        this.codeforcesCatalog = codeforcesCatalog;
        this.teamSolvedService = teamSolvedService;
        this.sampler = sampler;
        this.groupService = groupService;
        this.membershipService = membershipService;
        this.profiles = profiles;
        this.suggestions = new CodeforcesSuggestions(codeforcesCatalog, problemService, sampler);
    }

    public RecommendationResult recommend(Integer teamId, RecommendationCriteria criteria) {
        TeamTopicReportResponse report;
        try {
            report = reportService.getReport(teamId);
        } catch (TopicReportDataException exception) {
            return withoutHistory(teamId, criteria, exception);
        }
        validate(criteria.minDifficulty(), criteria.maxDifficulty());
        List<String> notices = new ArrayList<>();
        List<TopicPerformance> topics = priorities(report, criteria.topic());
        if (topics.isEmpty()) {
            if (criteria.topic() == null || criteria.topic().isBlank()) {
                return new RecommendationResult(report, List.of(), null, null, notices);
            }
            return unseenTopic(report, teamId, criteria);
        }
        Range range = range(teamId, criteria);
        Set<Integer> assigned = assigned(teamId);
        TeamHistory team = new TeamHistory(teamSolvedService.solved(teamId));
        Codeforces codeforces = new Codeforces();
        Set<String> proposed = new HashSet<>();
        List<ProblemRecommendation> result = new ArrayList<>();
        List<ProblemRecommendation> candidates = new ArrayList<>();
        // Fewer topics leave room for more alternatives per topic.
        int perTopic = Math.max(PER_TOPIC, MAX_CANDIDATES / topics.size());
        List<String> withoutOptions = new ArrayList<>();
        for (TopicPerformance topic : topics) {
            List<ProblemRecommendation> options = new ArrayList<>(
                    fromCatalog(topic, range, assigned, proposed, team, perTopic));
            int inCatalog = options.size();
            // The catalog comes first: Codeforces is consulted only when it cannot cover the default picks.
            if (options.size() < PER_TOPIC) {
                options.addAll(codeforces.options(topic, range, perTopic - options.size(), proposed, team));
            }
            if (options.isEmpty()) {
                withoutOptions.add(topic.topicName());
            }
            result.addAll(byDifficulty(defaults(options, inCatalog)));
            candidates.addAll(byDifficulty(options));
        }
        if (codeforces.failed) {
            notices.add("No se pudo consultar Codeforces; solo se muestran opciones del catálogo");
        }
        if (!withoutOptions.isEmpty()) {
            notices.add("No hay problemas adecuados sin asignar para: " + String.join(", ", withoutOptions)
                    + range.describe());
        }
        if (team.excludedAny) {
            notices.add(EXCLUDED_SOLVED);
        }
        notices.addAll(team.solved.notices());
        return new RecommendationResult(report, result, range.min(), range.max(), notices, candidates);
    }

    /** The report could not be built, so ownership is checked again here before anything of the team is read. */
    private RecommendationResult withoutHistory(Integer teamId, RecommendationCriteria criteria,
                                                TopicReportDataException cause) {
        if (cause.getErrors().isEmpty() || !NO_HISTORY.containsAll(cause.getErrors().keySet())) {
            throw cause;
        }
        MyTeamResponse team = ownTeam(teamId).orElseThrow(() -> cause);
        validate(criteria.minDifficulty(), criteria.maxDifficulty());
        List<String> notices = new ArrayList<>();
        notices.add("El equipo todavía no tiene resultados suficientes en KodikaLab: estas propuestas salen de "
                + "Codeforces y no se basan en resultados de la plataforma ni señalan temas débiles");
        Range requested = new Range(criteria.minDifficulty(), criteria.maxDifficulty());
        Range range = requested(criteria) ? requested : teamLevel(team, notices);
        return fromCodeforces(null, teamId, criteria.topic(), requested, range, notices);
    }

    private RecommendationResult unseenTopic(TeamTopicReportResponse report, Integer teamId,
                                             RecommendationCriteria criteria) {
        List<String> notices = new ArrayList<>();
        notices.add("El equipo no tiene actividad en el tema \"" + criteria.topic().strip() + "\": las propuestas "
                + "salen de Codeforces, sin datos de la plataforma sobre ese tema. Temas disponibles: "
                + report.topics().stream().map(TopicPerformance::topicName).collect(Collectors.joining(", ")));
        Range requested = new Range(criteria.minDifficulty(), criteria.maxDifficulty());
        Range range = range(teamId, criteria);
        if (!requested(criteria) && range.min() == null) {
            range = ownTeam(teamId).map(team -> teamLevel(team, notices)).orElse(range);
        }
        return fromCodeforces(report, teamId, criteria.topic(), requested, range, notices);
    }

    private RecommendationResult fromCodeforces(TeamTopicReportResponse report, Integer teamId, String topic,
                                                Range requested, Range range, List<String> notices) {
        var problemset = suggestions.problemset();
        if (problemset.isEmpty()) {
            notices.add(CodeforcesSuggestions.UNAVAILABLE);
            return new RecommendationResult(report, List.of(), range.min(), range.max(), notices);
        }
        TeamSolvedService.TeamSolved solved = teamSolvedService.solved(teamId);
        var query = new CodeforcesSuggestions.Query(topic, requested, range, solved, assigned(teamId));
        var found = suggestions.suggest(problemset.get(), query, notices);
        if (found.excludedSolved()) {
            notices.add(EXCLUDED_SOLVED);
        }
        notices.addAll(solved.notices());
        return new RecommendationResult(report, found.problems(), range.min(), range.max(), notices,
                found.candidates());
    }

    /** Real ratings of the active members win; otherwise the level the group expects; otherwise no range. */
    private Range teamLevel(MyTeamResponse team, List<String> notices) {
        List<Integer> ratings = membershipService.findMembersByTeamId(team.groupId()).stream()
                .filter(member -> member.status() == MembershipStatus.ACTIVO)
                .map(member -> storedRating(member.userId())).filter(Objects::nonNull).sorted().toList();
        if (!ratings.isEmpty()) {
            notices.add("Calculé la dificultad con el rating de Codeforces de " + ratings.size()
                    + (ratings.size() == 1 ? " integrante activo" : " integrantes activos"));
            return PracticeRecommendationService.window(median(ratings), null);
        }
        PractitionerLevel level = level(team.expectedLevel());
        if (level != null) {
            notices.add("Ningún integrante activo tiene rating de Codeforces: usé el nivel esperado del equipo ("
                    + level + ")");
            return PracticeRecommendationService.window(PracticeRecommendationService.referenceOf(level), null);
        }
        notices.add("No tengo ratings ni un nivel esperado reconocible del equipo: las propuestas van de menor a "
                + "mayor dificultad");
        return new Range(null, null);
    }

    private Integer storedRating(Integer userId) {
        try {
            // 0 is the column default for someone without a verified rating.
            Integer rating = profiles.requirePractitionerProfile(userId).getCodeforcesRating();
            return rating == null || rating <= 0 ? null : rating;
        } catch (NotFoundException missing) {
            return null;
        }
    }

    private static PractitionerLevel level(String expected) {
        if (expected == null || expected.isBlank()) {
            return null;
        }
        String text = CodeforcesTopicTags.fold(expected);
        if (text.contains("principiante") || text.contains("basico")) {
            return PractitionerLevel.PRINCIPIANTE;
        }
        if (text.contains("intermedio")) {
            return PractitionerLevel.INTERMEDIO;
        }
        return text.contains("avanzado") ? PractitionerLevel.AVANZADO : null;
    }

    private Optional<MyTeamResponse> ownTeam(Integer teamId) {
        return groupService.findMyTeams().stream().filter(team -> team.groupId().equals(teamId)).findFirst();
    }

    private Set<Integer> assigned(Integer teamId) {
        return assignmentService.findAssignedProblemsByTeamId(teamId).stream()
                .map(TeamAssignedProblem::problemId).collect(Collectors.toSet());
    }

    private static boolean requested(RecommendationCriteria criteria) {
        return criteria.minDifficulty() != null || criteria.maxDifficulty() != null;
    }

    private static int median(List<Integer> ordered) {
        int middle = ordered.size() / 2;
        return ordered.size() % 2 == 1 ? ordered.get(middle) : (ordered.get(middle - 1) + ordered.get(middle)) / 2;
    }

    /** Las propuestas por defecto salen del catálogo y Codeforces solo completa las que falten. */
    private List<ProblemRecommendation> defaults(List<ProblemRecommendation> options, int inCatalog) {
        List<ProblemRecommendation> picks =
                new ArrayList<>(sampler.spread(options.subList(0, inCatalog), PER_TOPIC));
        picks.addAll(sampler.spread(options.subList(inCatalog, options.size()), PER_TOPIC - picks.size()));
        return picks;
    }

    /** Sin tope de dificultad solo se reparte entre los más fáciles, para no saltar a problemas fuera de nivel. */
    static <T> List<T> pool(List<T> ordered, Range range, int count) {
        return range.max() != null ? ordered : ordered.subList(0, Math.min(ordered.size(), count * OPEN_POOL));
    }

    private static List<ProblemRecommendation> byDifficulty(List<ProblemRecommendation> options) {
        return options.stream().sorted(Comparator.comparing((ProblemRecommendation p) -> rating(p.difficulty()),
                Comparator.nullsLast(Comparator.naturalOrder()))).toList();
    }

    static void validate(Integer min, Integer max) {
        if ((min != null && (min < 0 || min > MAX_RATING)) || (max != null && (max < 0 || max > MAX_RATING))
                || (min != null && max != null && min > max)) {
            throw new BadRequestException("El rango de dificultad no es válido");
        }
    }

    private static List<TopicPerformance> priorities(TeamTopicReportResponse report, String wanted) {
        if (wanted == null || wanted.isBlank()) {
            return report.topics().stream().filter(TopicPerformance::lowestCoverage).limit(MAX_TOPICS).toList();
        }
        return report.topics().stream()
                // Same synonyms as the practitioner path: "Greedy" finds a catalog topic named "Voraces" and back.
                .filter(topic -> CodeforcesTopicTags.fold(topic.topicName()).equals(CodeforcesTopicTags.fold(wanted))
                        || CodeforcesTopicTags.matches(topic.topicName(), List.of(wanted))
                        || CodeforcesTopicTags.matches(wanted, List.of(topic.topicName())))
                .limit(1).toList();
    }

    /** A requested range wins; otherwise it starts at the median rating of what the team solved. */
    private Range range(Integer teamId, RecommendationCriteria criteria) {
        if (criteria.minDifficulty() != null || criteria.maxDifficulty() != null) {
            return new Range(criteria.minDifficulty(), criteria.maxDifficulty());
        }
        Set<Integer> solved = resolutionService.findResolutionsByTeamId(teamId).stream()
                .filter(resolution -> resolution.verdict() == Verdict.ACCEPTED)
                .map(TeamResolutionData::problemId).filter(Objects::nonNull).collect(Collectors.toSet());
        List<Integer> ratings = solved.isEmpty() ? List.of() : problemService.findSummariesByIds(solved).stream()
                .map(ProblemSummary::difficultyRating).map(ProblemRecommendationService::rating)
                .filter(Objects::nonNull).sorted().toList();
        if (ratings.isEmpty()) {
            return new Range(null, null);
        }
        int median = median(ratings);
        return new Range(median, median + STRETCH);
    }

    private List<ProblemRecommendation> fromCatalog(TopicPerformance topic, Range range, Set<Integer> assigned,
                                                    Set<String> proposed, TeamHistory team, int limit) {
        List<ProblemResponse> candidates = new ArrayList<>();
        ProblemPageResponse page;
        int number = 0;
        do {
            page = problemService.search(new ProblemSearch(null, topic.topicId(), null, null, number, PAGE_SIZE));
            page.items().stream()
                    .filter(problem -> !assigned.contains(problem.id()) && range.accepts(rating(problem.difficultyRating())))
                    .forEach(candidates::add);
        } while (++number < page.totalPages() && number < MAX_PAGES);
        List<ProblemResponse> open = candidates.stream()
                .sorted(Comparator.comparing((ProblemResponse p) -> rating(p.difficultyRating()),
                        Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(ProblemResponse::title))
                .filter(problem -> !proposed.contains(problem.url()) && !team.leavesOut(code(problem)))
                .toList();
        return sampler.spread(pool(open, range, limit), limit).stream()
                .filter(problem -> proposed.add(problem.url()))
                .map(problem -> new ProblemRecommendation(problem.id(), problem.title(), problem.url(),
                        topic.topicName(), problem.difficultyRating(), Source.CATALOG,
                        reason(topic, rating(problem.difficultyRating()), range)
                                + team.solved.claim(code(problem))))
                .toList();
    }

    private static String code(ProblemResponse problem) {
        return problem.sourcePlatform() == SourcePlatform.CODEFORCES ? problem.sourceCode() : null;
    }

    private static String reason(TopicPerformance topic, Integer difficulty, Range range) {
        String text = "Tema " + topic.topicName() + ": el equipo resolvió " + topic.solvedProblems() + " de "
                + topic.assignedProblems() + " problemas. ";
        return text + (difficulty == null ? "Sin dificultad registrada." : "Dificultad " + difficulty
                + range.describe() + ".");
    }

    private static Integer rating(String value) {
        if (value == null) {
            return null;
        }
        try {
            return Integer.valueOf(value.strip());
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    /** What the team solved during one request, remembering whether anything was left out because of it. */
    private static final class TeamHistory {
        private final TeamSolvedService.TeamSolved solved;
        private boolean excludedAny;

        private TeamHistory(TeamSolvedService.TeamSolved solved) {
            this.solved = solved;
        }

        private boolean leavesOut(String code) {
            boolean out = solved.excludes(code);
            excludedAny |= out;
            return out;
        }
    }

    /** Codeforces is only consulted when needed, at most once per request, and its failure is not fatal. */
    private final class Codeforces {
        private List<CodeforcesProblem> problems;
        private boolean failed;

        private List<ProblemRecommendation> options(TopicPerformance topic, Range range, int limit,
                                                    Set<String> proposed, TeamHistory team) {
            List<CodeforcesProblem> matching = load(codeforcesCatalog::problems).stream()
                    .filter(problem -> CodeforcesTopicTags.matches(topic.topicName(), problem.tags()))
                    .filter(problem -> range.accepts(problem.rating()))
                    .filter(problem -> !proposed.contains(problem.url()) && !team.leavesOut(problem.code()))
                    .sorted(Comparator.comparing(CodeforcesProblem::rating,
                            Comparator.nullsLast(Comparator.naturalOrder())))
                    .toList();
            List<CodeforcesProblem> candidates =
                    sampler.spread(pool(matching, range, CODEFORCES_CANDIDATES), CODEFORCES_CANDIDATES);
            if (candidates.isEmpty()) {
                return List.of();
            }
            Map<String, Integer> registered = problemService.findIdsBySourceCodes(SourcePlatform.CODEFORCES,
                    candidates.stream().map(CodeforcesProblem::code).toList());
            List<CodeforcesProblem> unregistered = candidates.stream()
                    .filter(problem -> !registered.containsKey(problem.code().toUpperCase(Locale.ROOT)))
                    .toList();
            return sampler.spread(unregistered, limit).stream()
                    .filter(problem -> proposed.add(problem.url()))
                    .map(problem -> new ProblemRecommendation(null, problem.name(), problem.url(), topic.topicName(),
                            problem.rating() == null ? null : problem.rating().toString(), Source.CODEFORCES,
                            reason(topic, problem.rating(), range) + team.solved.claim(problem.code())
                                    + " Aún no está en el catálogo: impórtalo antes de asignarlo."))
                    .toList();
        }

        private List<CodeforcesProblem> load(Supplier<List<CodeforcesProblem>> source) {
            if (problems == null) {
                try {
                    problems = source.get();
                } catch (CodeforcesUnavailableException exception) {
                    failed = true;
                    problems = List.of();
                }
            }
            return problems;
        }
    }

    record Range(Integer min, Integer max) {
        /** Without a range everything fits; with one, an unrated problem cannot be called compatible. */
        boolean accepts(Integer rating) {
            if (min == null && max == null) {
                return true;
            }
            return rating != null && (min == null || rating >= min) && (max == null || rating <= max);
        }

        String describe() {
            if (min != null && max != null) {
                return " (rango " + min + " a " + max + ")";
            }
            if (min != null) {
                return " (desde " + min + ")";
            }
            return max != null ? " (hasta " + max + ")" : "";
        }
    }
}
