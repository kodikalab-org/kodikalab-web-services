package com.kodika.kodikalab.recommendations;

import com.kodika.kodikalab.problems.codeforces.CodeforcesProblemCatalog;
import com.kodika.kodikalab.problems.problem.ProblemService;
import com.kodika.kodikalab.problems.problem.SourcePlatform;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesProblem;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesUnavailableException;
import com.kodika.kodikalab.recommendations.PracticeRecommendationService.Suggestion;
import com.kodika.kodikalab.recommendations.ProblemRecommendation.Source;
import com.kodika.kodikalab.recommendations.ProblemRecommendationService.Range;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Propuestas para un coach salidas solo de Codeforces, cuando la plataforma no tiene datos del equipo, del tema o del
 * integrante. Filtra y reparte igual que la práctica del practicante y, como en el resto de US-16, un problema que ya
 * está en el catálogo se ofrece desde él y nunca si el equipo ya lo tiene asignado.
 */
@Component
public class CodeforcesSuggestions {
    static final String UNAVAILABLE = "No se pudo consultar Codeforces, así que ahora no puedo proponer problemas";
    private static final String IMPORT_FIRST = " Aún no está en el catálogo: impórtalo antes de asignarlo.";

    private final CodeforcesProblemCatalog catalog;
    private final ProblemService problemService;
    private final CandidateSampler sampler;

    public CodeforcesSuggestions(CodeforcesProblemCatalog catalog, ProblemService problemService,
                                 CandidateSampler sampler) {
        this.catalog = catalog;
        this.problemService = problemService;
        this.sampler = sampler;
    }

    /** {@code topic} is {@code null} for any topic; {@code range} is the one actually applied. */
    record Query(String topic, Range requested, Range range, TeamSolvedService.TeamSolved solved,
                 Set<Integer> assigned) {
    }

    record Proposals(List<ProblemRecommendation> problems, List<ProblemRecommendation> candidates,
                     boolean excludedSolved) {
    }

    /** Empty when Codeforces does not answer and there is no copy of the problemset. */
    Optional<List<CodeforcesProblem>> problemset() {
        try {
            return Optional.of(catalog.problems());
        } catch (CodeforcesUnavailableException exception) {
            return Optional.empty();
        }
    }

    Proposals suggest(List<CodeforcesProblem> problemset, Query query, List<String> notices) {
        String topic = query.topic() == null || query.topic().isBlank() ? null : label(query.topic());
        List<CodeforcesProblem> rated = problemset.stream()
                .filter(problem -> problem.rating() != null && !problem.tags().contains("*special"))
                .filter(problem -> topic == null || CodeforcesTopicTags.matches(topic, problem.tags()))
                .sorted(Comparator.comparing(CodeforcesProblem::rating))
                .toList();
        List<CodeforcesProblem> open = rated.stream().filter(problem -> !query.solved().excludes(problem.code()))
                .toList();
        boolean excluded = open.size() < rated.size();
        var search = new PracticeRecommendationService.Search(open, "", PracticeRecommendationService.Goal.PRACTICE,
                query.requested(), query.range(), null, sampler);
        var found = search.run(topic == null ? List.of() : List.of(topic), false, notices);

        Map<String, CodeforcesProblem> byUrl = open.stream()
                .collect(Collectors.toMap(CodeforcesProblem::url, Function.identity(), (a, b) -> a));
        List<String> codes = found.candidates().stream().map(item -> byUrl.get(item.problem().url()).code()).toList();
        Map<String, Integer> registered = codes.isEmpty() ? Map.of()
                : problemService.findIdsBySourceCodes(SourcePlatform.CODEFORCES, codes);
        Function<Suggestion, ProblemRecommendation> card = item -> {
            CodeforcesProblem problem = byUrl.get(item.problem().url());
            Integer id = registered.get(problem.code().toUpperCase(Locale.ROOT));
            if (id != null && query.assigned().contains(id)) {
                return null;
            }
            ProblemRecommendation base = item.problem();
            return new ProblemRecommendation(id, base.title(), base.url(), base.topic(), base.difficulty(),
                    id == null ? Source.CODEFORCES : Source.CATALOG,
                    base.reason() + query.solved().claim(problem.code()) + (id == null ? IMPORT_FIRST : ""));
        };
        return new Proposals(found.defaults().stream().map(card).filter(Objects::nonNull).toList(),
                new ArrayList<>(found.candidates().stream().map(card).filter(Objects::nonNull).toList()), excluded);
    }

    /** The Spanish name of a known topic, however the coach wrote it; otherwise what was written. */
    private static String label(String topic) {
        String key = CodeforcesTopicTags.canonicalKey(topic);
        return key.equals(CodeforcesTopicTags.fold(topic)) && CodeforcesTopicTags.label(key).equals(key)
                ? topic.strip() : CodeforcesTopicTags.label(key);
    }
}
