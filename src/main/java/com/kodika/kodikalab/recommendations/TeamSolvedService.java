package com.kodika.kodikalab.recommendations;

import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfileService;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesClient;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesSubmission;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesUnavailableException;
import com.kodika.kodikalab.teams.groupmembership.GroupMembershipService;
import com.kodika.kodikalab.teams.groupmembership.MembershipStatus;
import com.kodika.kodikalab.teams.groupmembership.dto.GroupMemberData;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Qué resolvió en Codeforces cada integrante activo de un equipo, solo como cuenta por problema: nunca salen nombres ni
 * usuarios. El cliente de Codeforces espacia sus peticiones, así que cada historial se guarda un tiempo en memoria y una
 * petición deja de hacer consultas nuevas al agotar su tiempo; la siguiente continúa donde quedó. El permiso sobre el
 * equipo lo comprueba quien llama.
 */
@Service
public class TeamSolvedService {
    private static final Logger log = LoggerFactory.getLogger(TeamSolvedService.class);
    static final int HISTORY_LIMIT = 5000;
    private static final long CACHE_NANOS = Duration.ofHours(1).toNanos();
    /** No empieza consultas nuevas pasado este tiempo; la que está en curso puede terminar después. */
    private static final long BUDGET_NANOS = Duration.ofSeconds(20).toNanos();
    private static final int MAX_FAILURES_IN_A_ROW = 2;
    private static final int MAX_CACHED = 500;

    /**
     * {@code members} son los integrantes activos y {@code reviewed}, aquellos cuyo historial se leyó. {@code partial}
     * indica que algún historial quedó cortado y {@code pending}, que faltó tiempo para consultar a todos.
     */
    public record TeamSolved(int members, int reviewed, boolean partial, boolean pending,
                             Map<String, Integer> solvers) {
        public static final TeamSolved NONE = new TeamSolved(0, 0, false, false, Map.of());
        private static final TeamSolved UNAVAILABLE = new TeamSolved(-1, 0, false, false, Map.of());

        /** Se descarta cuando ya lo resolvió la mitad o más de los integrantes revisados. */
        boolean excludes(String code) {
            int count = solversOf(code);
            return count > 0 && count * 2 >= reviewed;
        }

        String claim(String code) {
            int count = solversOf(code);
            return count == 0 ? "" : " Lo resolvieron " + count + " de " + reviewed + " integrantes revisados.";
        }

        private int solversOf(String code) {
            return code == null ? 0 : solvers.getOrDefault(code.toUpperCase(Locale.ROOT), 0);
        }

        List<String> notices() {
            if (members < 0) {
                return List.of("No pude consultar los integrantes del equipo: las propuestas pueden incluir problemas "
                        + "que ya resolvieron");
            }
            List<String> notices = new ArrayList<>();
            String again = pending ? ". Vuelve a pedirlo en un momento para completar la revisión" : "";
            if (members > 0 && reviewed == 0) {
                notices.add("No pude revisar en Codeforces a ningún integrante activo (comprueba que tengan su usuario "
                        + "en el perfil): las propuestas pueden incluir problemas que ya resolvieron" + again);
            } else if (reviewed < members) {
                notices.add("Revisé en Codeforces a " + reviewed + " de " + members + " integrantes activos: las "
                        + "propuestas pueden incluir problemas que los demás ya resolvieron" + again);
            }
            if (partial) {
                notices.add("De algunos integrantes solo revisé sus " + HISTORY_LIMIT + " envíos más recientes");
            }
            return notices;
        }
    }

    /** {@code solved} es {@code null} cuando Codeforces no reconoce el usuario. */
    private record History(long readAt, Set<String> solved, boolean partial) {
    }

    private final GroupMembershipService memberships;
    private final PractitionerProfileService profiles;
    private final CodeforcesClient codeforces;
    private final LongSupplier nanoTime;
    private final Map<String, History> cache = new ConcurrentHashMap<>();

    @Autowired
    public TeamSolvedService(GroupMembershipService memberships, PractitionerProfileService profiles,
                             CodeforcesClient codeforces) {
        this(memberships, profiles, codeforces, System::nanoTime);
    }

    TeamSolvedService(GroupMembershipService memberships, PractitionerProfileService profiles,
                      CodeforcesClient codeforces, LongSupplier nanoTime) {
        this.memberships = memberships;
        this.profiles = profiles;
        this.codeforces = codeforces;
        this.nanoTime = nanoTime;
    }

    /** The caller must have checked that the authenticated coach may see this team. */
    public TeamSolved solved(Integer teamId) {
        List<Integer> active;
        try {
            active = memberships.findMembersByTeamId(teamId).stream()
                    .filter(member -> member.status() == MembershipStatus.ACTIVO)
                    .map(GroupMemberData::userId).distinct().toList();
        } catch (RuntimeException unavailable) {
            log.warn("Team members are not available: {}", unavailable.getClass().getName());
            return TeamSolved.UNAVAILABLE;
        }
        return review(active);
    }

    /** The same review for one person. The caller must have checked that they may be asked about. */
    public TeamSolved solvedByMember(Integer userId) {
        return review(List.of(userId));
    }

    private TeamSolved review(List<Integer> active) {
        long start = nanoTime.getAsLong();
        Map<String, Integer> solvers = new HashMap<>();
        int reviewed = 0;
        int failures = 0;
        boolean partial = false;
        boolean pending = false;
        for (Integer userId : active) {
            String handle = handle(userId);
            if (handle == null) {
                continue;
            }
            History history = cached(handle);
            if (history == null) {
                if (failures >= MAX_FAILURES_IN_A_ROW) {
                    continue;
                }
                if (nanoTime.getAsLong() - start >= BUDGET_NANOS) {
                    pending = true;
                    continue;
                }
                try {
                    history = read(handle);
                    failures = 0;
                } catch (CodeforcesUnavailableException exception) {
                    failures++;
                    continue;
                }
            }
            if (history.solved() == null) {
                continue;
            }
            reviewed++;
            partial |= history.partial();
            history.solved().forEach(code -> solvers.merge(code, 1, Integer::sum));
        }
        return new TeamSolved(active.size(), reviewed, partial, pending, Map.copyOf(solvers));
    }

    private String handle(Integer userId) {
        try {
            String handle = profiles.requirePractitionerProfile(userId).getCodeforcesHandle();
            return handle == null || handle.isBlank() ? null : handle.strip();
        } catch (NotFoundException missing) {
            return null;
        }
    }

    private History cached(String handle) {
        History history = cache.get(handle.toLowerCase(Locale.ROOT));
        return history == null || expired(history) ? null : history;
    }

    private boolean expired(History history) {
        return nanoTime.getAsLong() - history.readAt() >= CACHE_NANOS;
    }

    private History read(String handle) {
        History history;
        try {
            List<CodeforcesSubmission> submissions = codeforces.findHistory(handle, HISTORY_LIMIT);
            Set<String> solved = submissions.stream()
                    .filter(submission -> "OK".equals(submission.verdict()) && submission.contestId() != null)
                    .map(submission -> submission.contestId() + submission.index().toUpperCase(Locale.ROOT))
                    .collect(Collectors.toUnmodifiableSet());
            history = new History(nanoTime.getAsLong(), solved, submissions.size() >= HISTORY_LIMIT);
        } catch (NotFoundException unknownHandle) {
            history = new History(nanoTime.getAsLong(), null, false);
        }
        if (cache.size() >= MAX_CACHED) {
            cache.values().removeIf(this::expired);
            if (cache.size() >= MAX_CACHED) {
                cache.clear();
            }
        }
        cache.put(handle.toLowerCase(Locale.ROOT), history);
        return history;
    }
}
