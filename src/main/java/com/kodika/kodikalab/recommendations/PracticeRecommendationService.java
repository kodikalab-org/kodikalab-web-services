package com.kodika.kodikalab.recommendations;

import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.problems.codeforces.CodeforcesProblemCatalog;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesClient;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesProblem;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesSubmission;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesUnavailableException;
import com.kodika.kodikalab.recommendations.PractitionerTrainingService.Training;
import com.kodika.kodikalab.recommendations.ProblemRecommendation.Source;
import com.kodika.kodikalab.recommendations.ProblemRecommendationService.Range;
import com.kodika.kodikalab.users.User;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * US-16 para el practicante: filtra en Java el problemset de Codeforces según su perfil y lo que pidió, sin los
 * problemas que ya resolvió. Lo que no se pueda saber se informa en los avisos. No es transaccional a propósito: no
 * debe retener una conexión mientras responde Codeforces.
 */
@Service
public class PracticeRecommendationService {
    private static final int MAX_TOPICS = 5;
    private static final int PER_TOPIC = 3;
    private static final int WITHOUT_TOPIC = 6;
    private static final int PER_STAGE = 2;
    private static final int STAGE_CANDIDATES = ProblemRecommendationService.MAX_CANDIDATES / 3;
    /** Envíos que se leen como máximo; con más, no se puede saber todo lo que ya resolvió. */
    static final int HISTORY_LIMIT = 5000;
    /** Con menos problemas aceptados, el historial no basta para deducir una dificultad. */
    private static final int MIN_HISTORY = 5;

    public enum Goal {
        PRACTICE,
        CONTEST
    }

    /** Etapas de una preparación para concursos, relativas a la dificultad de referencia. */
    private enum Stage {
        WARMUP("calentamiento", -200, -100),
        LEVEL("tu nivel", 0, 100),
        CHALLENGE("reto", 200, 300);

        private final String label;
        private final int from;
        private final int to;

        Stage(String label, int from, int to) {
            this.label = label;
            this.from = from;
            this.to = to;
        }
    }

    public record Criteria(Goal goal, String topic, Integer minDifficulty, Integer maxDifficulty) {
    }

    /** {@code stage} es {@code null} salvo en una preparación para concursos. */
    public record Suggestion(ProblemRecommendation problem, String stage) {
    }

    /** {@code suggestions} son las propuestas por defecto y {@code candidates}, que las incluye, entre cuáles elegir. */
    public record Result(List<Suggestion> suggestions, List<Suggestion> candidates, List<String> notices) {
        public Result {
            suggestions = List.copyOf(suggestions);
            candidates = List.copyOf(candidates);
            notices = List.copyOf(notices);
        }
    }

    private final PractitionerTrainingService trainingService;
    private final CodeforcesProblemCatalog catalog;
    private final CodeforcesClient codeforces;

    public PracticeRecommendationService(PractitionerTrainingService trainingService, CodeforcesProblemCatalog catalog,
                                         CodeforcesClient codeforces) {
        this.trainingService = trainingService;
        this.catalog = catalog;
        this.codeforces = codeforces;
    }

    /** The caller must have checked that {@code user} is the authenticated, active practitioner. */
    public Result recommend(User user, Criteria criteria, Integer openTeamId) {
        ProblemRecommendationService.validate(criteria.minDifficulty(), criteria.maxDifficulty());
        Training training = trainingService.training(user, openTeamId);
        List<String> notices = new ArrayList<>();
        History history = history(training.codeforcesHandle(), notices);
        List<CodeforcesProblem> problemset;
        try {
            problemset = catalog.problems();
        } catch (CodeforcesUnavailableException exception) {
            notices.add("No se pudo consultar Codeforces, así que ahora no puedo proponer problemas");
            return new Result(List.of(), List.of(), notices);
        }
        Integer reference = training.rating() != null ? training.rating() : history.typicalRating();
        List<CodeforcesProblem> open = problemset.stream()
                .filter(problem -> problem.rating() != null && !problem.tags().contains("*special"))
                .filter(problem -> !history.solved(problem))
                .sorted(Comparator.comparing(CodeforcesProblem::rating))
                .toList();

        boolean requestedRange = criteria.minDifficulty() != null || criteria.maxDifficulty() != null;
        Range requested = new Range(criteria.minDifficulty(), criteria.maxDifficulty());
        if (criteria.goal() == Goal.CONTEST) {
            // A requested range wins: the stages are placed inside it, starting at its lower bound when there is one.
            if (criteria.minDifficulty() != null) {
                reference = criteria.minDifficulty() - Stage.WARMUP.from;
            } else if (criteria.maxDifficulty() != null) {
                reference = criteria.maxDifficulty() - Stage.CHALLENGE.to;
            }
            if (reference == null) {
                notices.add("Para armar el plan de concurso necesito una dificultad de referencia: indica un rango de "
                        + "dificultad o completa tu usuario y rating de Codeforces");
                return new Result(List.of(), List.of(), notices);
            }
        } else if (!requestedRange && reference == null) {
            notices.add("No tengo tu rating ni historial suficiente: las propuestas van de menor a mayor dificultad");
        }
        Range range = requestedRange || reference == null ? requested
                : new Range(reference, reference + ProblemRecommendationService.STRETCH);
        Search search = new Search(open, history.claim(), criteria.goal(), requested, range, reference);

        boolean named = criteria.topic() != null && !criteria.topic().isBlank();
        List<String> topics = named ? List.of(criteria.topic().strip()) : training.topicsToReinforce();
        List<String> topicNotices = new ArrayList<>();
        Found found = search.run(topics, !named && !topics.isEmpty(), topicNotices);
        if (found.candidates().isEmpty() && !named && !topics.isEmpty()) {
            notices.add("No encontré problemas de Codeforces para tus temas por reforzar (" + String.join(", ", topics)
                    + "), así que las propuestas son de otros temas");
            topicNotices.clear();
            found = search.run(List.of(), false, topicNotices);
        }
        notices.addAll(topicNotices);
        return new Result(found.defaults(), found.candidates(), notices);
    }

    private History history(String handle, List<String> notices) {
        if (handle == null) {
            notices.add("No tienes un usuario de Codeforces en tu perfil, así que no puedo excluir los problemas que "
                    + "ya resolviste");
            return History.UNKNOWN;
        }
        List<CodeforcesSubmission> submissions;
        try {
            submissions = codeforces.findHistory(handle, HISTORY_LIMIT);
        } catch (CodeforcesUnavailableException exception) {
            notices.add("No se pudo consultar tu historial de Codeforces: las propuestas pueden incluir problemas que "
                    + "ya resolviste");
            return History.UNKNOWN;
        } catch (NotFoundException exception) {
            notices.add("Codeforces no reconoce el usuario de tu perfil: revísalo. No pude excluir los problemas que "
                    + "ya resolviste");
            return History.UNKNOWN;
        }
        Map<String, Optional<Integer>> solved = new HashMap<>();
        submissions.stream()
                .filter(submission -> "OK".equals(submission.verdict()) && submission.contestId() != null)
                .forEach(submission -> solved.put(code(submission.contestId(), submission.index()),
                        Optional.ofNullable(submission.rating())));
        boolean partial = submissions.size() >= HISTORY_LIMIT;
        if (partial) {
            notices.add("Solo revisé tus " + HISTORY_LIMIT + " envíos más recientes de Codeforces: las propuestas "
                    + "pueden incluir problemas que resolviste antes");
        }
        if (solved.size() < MIN_HISTORY) {
            notices.add("Tu historial de Codeforces es muy corto (" + solved.size()
                    + (solved.size() == 1 ? " problema aceptado)" : " problemas aceptados)"));
        }
        return new History(true, partial, solved);
    }

    private static String code(int contestId, String index) {
        return contestId + index.toUpperCase(Locale.ROOT);
    }

    /** Problemas aceptados y su dificultad; {@code known = false} si no se pudo leer. */
    private record History(boolean known, boolean partial, Map<String, Optional<Integer>> accepted) {
        private static final History UNKNOWN = new History(false, false, Map.of());

        /** What a card may say about a proposed problem: never more than was actually read. */
        String claim() {
            if (!known) {
                return "";
            }
            return partial ? " No aparece entre los aceptados de tus " + HISTORY_LIMIT
                    + " envíos más recientes de Codeforces."
                    : " Según tu historial de Codeforces, no aparece entre tus problemas aceptados.";
        }

        boolean solved(CodeforcesProblem problem) {
            return accepted.containsKey(code(problem.contestId(), problem.index()));
        }

        /** Median rating of what was solved, only when there is enough of it. */
        Integer typicalRating() {
            List<Integer> ratings = accepted.values().stream().map(rating -> rating.orElse(null))
                    .filter(Objects::nonNull).sorted().toList();
            return ratings.size() < MIN_HISTORY ? null : ratings.get(ratings.size() / 2);
        }
    }

    private record Found(List<Suggestion> defaults, List<Suggestion> candidates) {
    }

    /** One filtering pass over the open problems, either for some topics or for any of them. */
    private record Search(List<CodeforcesProblem> open, String historyClaim, Goal goal, Range requested, Range range,
                          Integer reference) {

        Found run(List<String> topics, boolean reinforcing, List<String> notices) {
            return goal == Goal.CONTEST ? stages(topics, reinforcing, notices)
                    : practice(topics, reinforcing, notices);
        }

        private Found practice(List<String> topics, boolean reinforcing, List<String> notices) {
            List<Suggestion> defaults = new ArrayList<>();
            List<Suggestion> candidates = new ArrayList<>();
            if (topics.isEmpty()) {
                open.stream().filter(problem -> range.accepts(problem.rating()))
                        .limit(ProblemRecommendationService.MAX_CANDIDATES)
                        .forEach(problem -> candidates.add(
                                suggestion(problem, anyTopic(problem), range, null, false)));
                defaults.addAll(first(candidates, WITHOUT_TOPIC));
                if (candidates.isEmpty()) {
                    notices.add("No hay problemas sin resolver" + range.describe());
                }
                return new Found(defaults, candidates);
            }
            Set<String> proposed = new HashSet<>();
            List<String> empty = new ArrayList<>();
            List<String> wanted = topics.stream().limit(MAX_TOPICS).toList();
            // Fewer topics leave room for more alternatives per topic.
            int perTopic = Math.max(PER_TOPIC, ProblemRecommendationService.MAX_CANDIDATES / wanted.size());
            for (String topic : wanted) {
                List<Suggestion> found = open.stream()
                        .filter(problem -> range.accepts(problem.rating())
                                && CodeforcesTopicTags.matches(topic, problem.tags()))
                        .filter(problem -> proposed.add(problem.code()))
                        .limit(perTopic)
                        .map(problem -> suggestion(problem, topic, range, null, reinforcing))
                        .toList();
                if (found.isEmpty()) {
                    empty.add(topic);
                }
                defaults.addAll(first(found, PER_TOPIC));
                candidates.addAll(found);
            }
            if (!empty.isEmpty()) {
                notices.add("No hay problemas de Codeforces sin resolver para: " + String.join(", ", empty)
                        + range.describe());
            }
            return new Found(defaults, candidates);
        }

        private Found stages(List<String> topics, boolean reinforcing, List<String> notices) {
            List<Suggestion> defaults = new ArrayList<>();
            List<Suggestion> candidates = new ArrayList<>();
            List<String> empty = new ArrayList<>();
            for (Stage stage : Stage.values()) {
                Range window = new Range(reference + stage.from, reference + stage.to);
                List<Suggestion> found = open.stream()
                        .filter(problem -> window.accepts(problem.rating()) && requested.accepts(problem.rating()))
                        .filter(problem -> topics.isEmpty() || matching(topics, problem).isPresent())
                        .limit(STAGE_CANDIDATES)
                        .map(problem -> suggestion(problem, matching(topics, problem).orElse(anyTopic(problem)),
                                window, stage, reinforcing))
                        .toList();
                if (found.isEmpty()) {
                    empty.add(stage.label + window.describe());
                }
                defaults.addAll(first(found, PER_STAGE));
                candidates.addAll(found);
            }
            if (!empty.isEmpty()) {
                notices.add("No hay problemas adecuados para estas etapas: " + String.join(", ", empty));
            }
            return new Found(defaults, candidates);
        }

        private static List<Suggestion> first(List<Suggestion> suggestions, int count) {
            return suggestions.subList(0, Math.min(count, suggestions.size()));
        }

        private static Optional<String> matching(List<String> topics, CodeforcesProblem problem) {
            return topics.stream().filter(topic -> CodeforcesTopicTags.matches(topic, problem.tags())).findFirst();
        }

        private static String anyTopic(CodeforcesProblem problem) {
            return problem.tags().isEmpty() ? "Sin tema" : CodeforcesTopicTags.label(problem.tags().getFirst());
        }

        private Suggestion suggestion(CodeforcesProblem problem, String topic, Range applied, Stage stage,
                                      boolean reinforcing) {
            StringBuilder reason = new StringBuilder();
            if (stage != null) {
                reason.append("Etapa de ").append(stage.label).append(". ");
            }
            reason.append("Tema ").append(topic).append(", dificultad ").append(problem.rating())
                    .append(applied.describe()).append('.');
            if (reinforcing) {
                reason.append(" Es un tema que te conviene reforzar.");
            }
            reason.append(historyClaim);
            return new Suggestion(new ProblemRecommendation(null, problem.name(), problem.url(), topic,
                    problem.rating().toString(), Source.CODEFORCES, reason.toString()),
                    stage == null ? null : stage.name());
        }
    }
}
