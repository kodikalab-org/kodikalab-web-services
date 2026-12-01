package com.kodika.kodikalab.recommendations;

import com.kodika.kodikalab.analytics.TeamTopicReportService;
import com.kodika.kodikalab.analytics.dto.TeamTopicReportResponse;
import com.kodika.kodikalab.analytics.dto.TeamTopicReportResponse.TopicPerformance;
import com.kodika.kodikalab.common.exception.BadRequestException;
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
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesProblem;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesUnavailableException;
import com.kodika.kodikalab.recommendations.ProblemRecommendation.Source;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * US-16: propone problemas para los temas con menor cobertura de un equipo. El permiso y la suficiencia de datos los
 * comprueba {@link TeamTopicReportService}, que se consulta primero.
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
    /** Sin tope de dificultad, los candidatos salen de este múltiplo de lo pedido entre los más fáciles. */
    private static final int OPEN_POOL = 3;
    /** Candidatos de Codeforces que se contrastan con el catálogo por tema. */
    private static final int CODEFORCES_CANDIDATES = 100;
    private static final int MAX_RATING = 10_000;

    private final TeamTopicReportService reportService;
    private final CompetitionProblemService assignmentService;
    private final ProblemResolutionService resolutionService;
    private final ProblemService problemService;
    private final CodeforcesProblemCatalog codeforcesCatalog;
    private final TeamSolvedService teamSolvedService;
    private final CandidateSampler sampler;

    public ProblemRecommendationService(TeamTopicReportService reportService,
                                        CompetitionProblemService assignmentService,
                                        ProblemResolutionService resolutionService, ProblemService problemService,
                                        CodeforcesProblemCatalog codeforcesCatalog,
                                        TeamSolvedService teamSolvedService, CandidateSampler sampler) {
        this.reportService = reportService;
        this.assignmentService = assignmentService;
        this.resolutionService = resolutionService;
        this.problemService = problemService;
        this.codeforcesCatalog = codeforcesCatalog;
        this.teamSolvedService = teamSolvedService;
        this.sampler = sampler;
    }

    public RecommendationResult recommend(Integer teamId, RecommendationCriteria criteria) {
        TeamTopicReportResponse report = reportService.getReport(teamId);
        validate(criteria.minDifficulty(), criteria.maxDifficulty());
        List<String> notices = new ArrayList<>();
        List<TopicPerformance> topics = priorities(report, criteria.topic(), notices);
        if (topics.isEmpty()) {
            return new RecommendationResult(report, List.of(), null, null, notices);
        }
        Range range = range(teamId, criteria);
        Set<Integer> assigned = assignmentService.findAssignedProblemsByTeamId(teamId).stream()
                .map(TeamAssignedProblem::problemId).collect(Collectors.toSet());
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
            notices.add("Dejé fuera problemas que ya resolvió la mitad o más de los integrantes revisados");
        }
        notices.addAll(team.solved.notices());
        return new RecommendationResult(report, result, range.min(), range.max(), notices, candidates);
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

    private static List<TopicPerformance> priorities(TeamTopicReportResponse report, String wanted,
                                                     List<String> notices) {
        if (wanted == null || wanted.isBlank()) {
            return report.topics().stream().filter(TopicPerformance::lowestCoverage).limit(MAX_TOPICS).toList();
        }
        List<TopicPerformance> named = report.topics().stream()
                // Same synonyms as the practitioner path: "Greedy" finds a catalog topic named "Voraces" and back.
                .filter(topic -> CodeforcesTopicTags.fold(topic.topicName()).equals(CodeforcesTopicTags.fold(wanted))
                        || CodeforcesTopicTags.matches(topic.topicName(), List.of(wanted))
                        || CodeforcesTopicTags.matches(wanted, List.of(topic.topicName())))
                .limit(1).toList();
        if (named.isEmpty()) {
            notices.add("El equipo no tiene actividad en el tema \"" + wanted.strip() + "\". Temas disponibles: "
                    + report.topics().stream().map(TopicPerformance::topicName).collect(Collectors.joining(", ")));
        }
        return named;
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
        int middle = ratings.size() / 2;
        int median = ratings.size() % 2 == 1 ? ratings.get(middle)
                : (ratings.get(middle - 1) + ratings.get(middle)) / 2;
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
