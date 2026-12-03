package com.kodika.kodikalab.recommendations;

import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.problems.codeforces.CodeforcesProblemCatalog;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfile;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfileService;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesClient;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesProblem;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesSubmission;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesUnavailableException;
import com.kodika.kodikalab.users.User;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Resumen del perfil de Codeforces del practicante autenticado, calculado en Java para que el agente lo pida solo cuando
 * lo necesita. No incluye el usuario de Codeforces. Solo cuenta lo que se leyó: lo que falte se informa en los avisos.
 * Quien llama comprueba que {@code user} sea el practicante autenticado. No es transaccional a propósito.
 */
@Service
public class CodeforcesProfileSummaryService {
    static final int HISTORY_LIMIT = 5000;
    private static final Duration CACHE_TTL = Duration.ofMinutes(15);
    private static final Duration RECENT = Duration.ofDays(30);
    private static final int MAX_CACHED = 500;
    private static final int SHOWN = 5;
    /** Temas habituales en competencias, para señalar cuáles casi no se han practicado. */
    private static final List<String> CORE_TAGS = List.of("implementation", "greedy", "math", "dp", "data structures",
            "graphs", "binary search", "strings", "two pointers", "trees", "number theory", "combinatorics",
            "geometry");

    public record Bucket(String label, int solved) {
    }

    /** {@code facts} queda vacío cuando no se pudo leer el historial; {@code notices} explica por qué. */
    public record Summary(List<String> facts, List<Bucket> solvedByDifficulty, List<String> notices) {
        public Summary {
            facts = List.copyOf(facts);
            solvedByDifficulty = List.copyOf(solvedByDifficulty);
            notices = List.copyOf(notices);
        }

        private static Summary unavailable(String notice) {
            return new Summary(List.of(), List.of(), List.of(notice));
        }
    }

    private record Cached(Instant readAt, Summary summary) {
    }

    private final PractitionerProfileService profiles;
    private final CodeforcesClient codeforces;
    private final CodeforcesProblemCatalog catalog;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    @Autowired
    public CodeforcesProfileSummaryService(PractitionerProfileService profiles, CodeforcesClient codeforces,
                                           CodeforcesProblemCatalog catalog) {
        this(profiles, codeforces, catalog, Clock.systemUTC());
    }

    CodeforcesProfileSummaryService(PractitionerProfileService profiles, CodeforcesClient codeforces,
                                    CodeforcesProblemCatalog catalog, Clock clock) {
        this.profiles = profiles;
        this.codeforces = codeforces;
        this.catalog = catalog;
        this.clock = clock;
    }

    public Summary summary(User user) {
        PractitionerProfile profile;
        try {
            profile = profiles.requirePractitionerProfile(user.getId());
        } catch (NotFoundException missing) {
            profile = null;
        }
        String handle = profile == null ? null : profile.getCodeforcesHandle();
        if (handle == null || handle.isBlank()) {
            return Summary.unavailable("No tienes un usuario de Codeforces en tu perfil: agrégalo para ver tu resumen");
        }
        handle = handle.strip();
        String key = handle.toLowerCase(Locale.ROOT);
        Instant now = clock.instant();
        Cached cached = cache.get(key);
        if (cached != null && now.isBefore(cached.readAt().plus(CACHE_TTL))) {
            return cached.summary();
        }
        List<CodeforcesSubmission> submissions;
        try {
            submissions = codeforces.findHistory(handle, HISTORY_LIMIT);
        } catch (CodeforcesUnavailableException exception) {
            return Summary.unavailable("No se pudo consultar Codeforces. Vuelve a intentarlo en un momento");
        } catch (NotFoundException exception) {
            return Summary.unavailable("Codeforces no reconoce el usuario de tu perfil: revísalo");
        }

        List<String> facts = new ArrayList<>();
        List<String> notices = new ArrayList<>();
        boolean complete = true;
        try {
            Integer rating = codeforces.requireUser(handle).rating();
            facts.add(rating == null ? "Todavía no tiene rating en Codeforces"
                    : "Rating actual de Codeforces: " + rating);
        } catch (CodeforcesUnavailableException | NotFoundException exception) {
            complete = false;
            Integer stored = profile.getCodeforcesRating();
            if (stored != null && stored > 0) {
                facts.add("Rating guardado en el perfil, que puede estar desactualizado: " + stored);
            }
        }
        Map<String, CodeforcesProblem> problemset = Map.of();
        try {
            problemset = catalog.problems().stream().collect(Collectors.toMap(
                    problem -> code(problem.contestId(), problem.index()), Function.identity(), (a, b) -> a));
        } catch (CodeforcesUnavailableException exception) {
            complete = false;
            notices.add("No se pudo leer la lista de problemas de Codeforces, así que faltan los temas y los nombres");
        }

        // Newest first, as Codeforces sends them; a problem counts once however many times it was sent.
        List<CodeforcesSubmission> newest = submissions.stream()
                .filter(submission -> submission.contestId() != null)
                .sorted(Comparator.comparingLong(CodeforcesSubmission::creationTimeSeconds).reversed())
                .toList();
        Map<String, CodeforcesSubmission> solved = new LinkedHashMap<>();
        Map<String, CodeforcesSubmission> recent = new LinkedHashMap<>();
        long since = now.minus(RECENT).getEpochSecond();
        for (CodeforcesSubmission submission : newest) {
            if ("OK".equals(submission.verdict())) {
                String code = code(submission.contestId(), submission.index());
                solved.putIfAbsent(code, submission);
                if (submission.creationTimeSeconds() >= since) {
                    recent.putIfAbsent(code, submission);
                }
            }
        }
        Map<String, CodeforcesSubmission> pending = new LinkedHashMap<>();
        for (CodeforcesSubmission submission : newest) {
            String code = code(submission.contestId(), submission.index());
            if (submission.verdict() != null && !"TESTING".equals(submission.verdict()) && !solved.containsKey(code)) {
                pending.putIfAbsent(code, submission);
            }
        }

        long accepted = submissions.stream().filter(submission -> "OK".equals(submission.verdict())).count();
        facts.add("Problemas resueltos: " + solved.size());
        if (!submissions.isEmpty()) {
            facts.add("Envíos aceptados: " + accepted + " de " + submissions.size() + " ("
                    + Math.round(accepted * 100.0 / submissions.size()) + " %)");
        }
        facts.add("Problemas con envío aceptado en los últimos 30 días: " + recent.size());
        if (!problemset.isEmpty() && !solved.isEmpty()) {
            topics(solved, problemset, facts);
        }
        if (!pending.isEmpty()) {
            Map<String, CodeforcesProblem> known = problemset;
            facts.add("Intentados sin resolver, los más recientes: " + pending.entrySet().stream().limit(SHOWN)
                    .map(entry -> describe(entry.getKey(), entry.getValue(), known.get(entry.getKey())))
                    .collect(Collectors.joining(", ")));
        }
        if (submissions.size() >= HISTORY_LIMIT) {
            notices.add("Solo revisé los " + HISTORY_LIMIT + " envíos más recientes de Codeforces: las cifras no "
                    + "cubren todo el historial");
        }

        Summary summary = new Summary(facts, byDifficulty(solved), notices);
        if (complete) {
            if (cache.size() >= MAX_CACHED) {
                cache.clear();
            }
            cache.put(key, new Cached(now, summary));
        }
        return summary;
    }

    private static void topics(Map<String, CodeforcesSubmission> solved, Map<String, CodeforcesProblem> problemset,
                               List<String> facts) {
        Map<String, Integer> byTag = new LinkedHashMap<>();
        solved.keySet().stream().map(problemset::get).filter(problem -> problem != null)
                .flatMap(problem -> problem.tags().stream()).filter(tag -> !tag.startsWith("*"))
                .forEach(tag -> byTag.merge(tag, 1, Integer::sum));
        if (byTag.isEmpty()) {
            return;
        }
        List<String> most = byTag.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(SHOWN).map(Map.Entry::getKey).toList();
        facts.add("Temas con más resueltos: " + counted(most, byTag));
        List<String> least = CORE_TAGS.stream().filter(tag -> !most.contains(tag))
                .sorted(Comparator.comparing((String tag) -> byTag.getOrDefault(tag, 0)))
                .limit(SHOWN).toList();
        facts.add("Temas poco practicados (resueltos): " + counted(least, byTag));
    }

    private static String counted(List<String> tags, Map<String, Integer> byTag) {
        return tags.stream().map(tag -> CodeforcesTopicTags.label(tag) + " " + byTag.getOrDefault(tag, 0))
                .collect(Collectors.joining(", "));
    }

    private static String describe(String code, CodeforcesSubmission submission, CodeforcesProblem problem) {
        List<String> extra = new ArrayList<>();
        if (submission.rating() != null) {
            extra.add(submission.rating().toString());
        }
        if (problem != null && !problem.tags().isEmpty()) {
            extra.add(CodeforcesTopicTags.label(problem.tags().getFirst()));
        }
        return (problem == null ? code : problem.name())
                + (extra.isEmpty() ? "" : " (" + String.join("; ", extra) + ")");
    }

    /** Solo los tramos con algún resuelto; los problemas sin dificultad no se cuentan. */
    private static List<Bucket> byDifficulty(Map<String, CodeforcesSubmission> solved) {
        int[] from = {0, 1000, 1200, 1400, 1600, 1900};
        String[] labels = {"Hasta 999", "1000 a 1199", "1200 a 1399", "1400 a 1599", "1600 a 1899", "1900 o más"};
        int[] counts = new int[from.length];
        solved.values().stream().map(CodeforcesSubmission::rating).filter(rating -> rating != null)
                .forEach(rating -> {
                    int index = from.length - 1;
                    while (index > 0 && rating < from[index]) {
                        index--;
                    }
                    counts[index]++;
                });
        List<Bucket> buckets = new ArrayList<>();
        for (int i = 0; i < from.length; i++) {
            if (counts[i] > 0) {
                buckets.add(new Bucket(labels[i], counts[i]));
            }
        }
        return buckets;
    }

    private static String code(int contestId, String index) {
        return contestId + index.toUpperCase(Locale.ROOT);
    }
}
