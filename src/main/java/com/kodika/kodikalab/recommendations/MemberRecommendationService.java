package com.kodika.kodikalab.recommendations;

import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.competitions.competitionproblem.CompetitionProblemService;
import com.kodika.kodikalab.competitions.competitionproblem.dto.TeamAssignedProblem;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.profiles.practitioner.PractitionerLevel;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfile;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfileService;
import com.kodika.kodikalab.profiles.practitioner.integration.CodeforcesProblem;
import com.kodika.kodikalab.recommendations.ProblemRecommendationService.Range;
import com.kodika.kodikalab.teams.groupmembership.GroupMembershipService;
import com.kodika.kodikalab.teams.groupmembership.MembershipStatus;
import com.kodika.kodikalab.teams.studygroup.StudyGroupService;
import com.kodika.kodikalab.teams.studygroup.dto.MyTeamResponse;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * US-16 para un coach: problemas para un integrante de sus propios grupos, a partir de su perfil y de lo que ya resolvió
 * en Codeforces. Quién pregunta sale de la sesión y solo se leen los integrantes activos de sus grupos; un nombre que no
 * está entre ellos no revela si la persona existe. De su cuenta solo sale el nombre: nunca el correo ni su usuario de
 * Codeforces. No es transaccional a propósito: no debe retener una conexión mientras responde Codeforces.
 */
@Service
public class MemberRecommendationService {
    public enum Status {
        FOUND,
        AMBIGUOUS,
        NOT_FOUND
    }

    /** One person the name may refer to; {@code label} identifies them among the coach's members. */
    public record Option(String label, List<String> teams) {
    }

    /** {@code options} only when the name is ambiguous and {@code result} only when the person was found. */
    public record Outcome(Status status, List<Option> options, RecommendationResult result) {
    }

    private record Member(Integer userId, String name, List<MyTeamResponse> teams) {
        private boolean in(Integer teamId) {
            return teams.stream().anyMatch(team -> team.groupId().equals(teamId));
        }
    }

    private final CurrentUserResolver currentUserResolver;
    private final StudyGroupService groupService;
    private final GroupMembershipService membershipService;
    private final PractitionerProfileService profiles;
    private final TeamSolvedService teamSolvedService;
    private final CompetitionProblemService assignmentService;
    private final CodeforcesSuggestions suggestions;

    public MemberRecommendationService(CurrentUserResolver currentUserResolver, StudyGroupService groupService,
                                       GroupMembershipService membershipService, PractitionerProfileService profiles,
                                       TeamSolvedService teamSolvedService,
                                       CompetitionProblemService assignmentService, CodeforcesSuggestions suggestions) {
        this.currentUserResolver = currentUserResolver;
        this.groupService = groupService;
        this.membershipService = membershipService;
        this.profiles = profiles;
        this.teamSolvedService = teamSolvedService;
        this.assignmentService = assignmentService;
        this.suggestions = suggestions;
    }

    /**
     * @param memberName  as the coach wrote it, or a label returned for an ambiguous name
     * @param namedTeamId group the coach named, to look only there; {@code null} for any own group
     * @param openTeamId  group open in the application, used to settle an ambiguous name
     */
    public Outcome recommend(String memberName, Integer namedTeamId, Integer openTeamId,
                             RecommendationCriteria criteria) {
        User coach = currentUserResolver.currentUser();
        if (coach.getStatus() != UserStatus.ACTIVO || coach.getRole() != Role.COACH) {
            throw new ForbiddenException("Solo un coach activo puede pedir problemas para un integrante");
        }
        ProblemRecommendationService.validate(criteria.minDifficulty(), criteria.maxDifficulty());
        List<MyTeamResponse> own = groupService.findMyTeams();
        if (namedTeamId != null && own.stream().noneMatch(team -> team.groupId().equals(namedTeamId))) {
            return notFound();
        }
        Map<String, Member> members = labelled(activeMembers(own));
        Map<String, Member> matches = matching(members, memberName, namedTeamId);
        if (openTeamId != null && matches.values().stream().anyMatch(member -> member.in(openTeamId))) {
            matches.values().removeIf(member -> !member.in(openTeamId));
        }
        if (matches.isEmpty()) {
            return notFound();
        }
        if (matches.size() > 1) {
            return new Outcome(Status.AMBIGUOUS, matches.entrySet().stream()
                    .map(entry -> new Option(entry.getKey(),
                            entry.getValue().teams().stream().map(MyTeamResponse::name).toList()))
                    .sorted(Comparator.comparing(Option::label)).toList(), null);
        }
        Member member = matches.values().iterator().next();
        Integer teamId = namedTeamId != null ? namedTeamId
                : member.in(openTeamId) ? openTeamId : member.teams().getFirst().groupId();
        return new Outcome(Status.FOUND, List.of(), propose(member.userId(), teamId, criteria));
    }

    private static Outcome notFound() {
        return new Outcome(Status.NOT_FOUND, List.of(), null);
    }

    /** One entry per person, however many of the coach's groups they are active in. */
    private List<Member> activeMembers(List<MyTeamResponse> own) {
        Map<Integer, Member> members = new LinkedHashMap<>();
        for (MyTeamResponse team : own) {
            membershipService.findMembersByTeamId(team.groupId()).stream()
                    .filter(data -> data.status() == MembershipStatus.ACTIVO && data.fullName() != null)
                    .forEach(data -> members.computeIfAbsent(data.userId(),
                            id -> new Member(id, flat(data.fullName()), new ArrayList<>())).teams().add(team));
        }
        return List.copyOf(members.values());
    }

    /** Namesakes get a visible number, the same on every request while they remain members. */
    private static Map<String, Member> labelled(List<Member> members) {
        Map<String, List<Member>> byName = members.stream().sorted(Comparator.comparing(Member::userId))
                .collect(Collectors.groupingBy(member -> fold(member.name()), LinkedHashMap::new,
                        Collectors.toList()));
        Map<String, Member> labels = new LinkedHashMap<>();
        for (List<Member> namesakes : byName.values()) {
            for (int i = 0; i < namesakes.size(); i++) {
                String name = namesakes.get(i).name();
                labels.put(namesakes.size() == 1 ? name : name + " (" + (i + 1) + ")", namesakes.get(i));
            }
        }
        return labels;
    }

    /** An exact label wins, then an exact full name, then every name holding all the written words. */
    private static Map<String, Member> matching(Map<String, Member> members, String memberName, Integer namedTeamId) {
        Map<String, Member> candidates = new LinkedHashMap<>(members);
        if (namedTeamId != null) {
            candidates.values().removeIf(member -> !member.in(namedTeamId));
        }
        if (memberName == null || memberName.isBlank()) {
            return new LinkedHashMap<>();
        }
        String wanted = fold(memberName);
        Set<String> words = Set.copyOf(Arrays.asList(wanted.split(" ")));
        for (var rule : List.<java.util.function.Predicate<Map.Entry<String, Member>>>of(
                entry -> fold(entry.getKey()).equals(wanted),
                entry -> fold(entry.getValue().name()).equals(wanted),
                entry -> Arrays.asList(fold(entry.getValue().name()).split(" ")).containsAll(words))) {
            Map<String, Member> found = new LinkedHashMap<>();
            candidates.entrySet().stream().filter(rule).forEach(e -> found.put(e.getKey(), e.getValue()));
            if (!found.isEmpty()) {
                return found;
            }
        }
        return new LinkedHashMap<>();
    }

    private RecommendationResult propose(Integer userId, Integer teamId, RecommendationCriteria criteria) {
        List<String> notices = new ArrayList<>();
        notices.add("Propuestas para un integrante: se basan en su perfil y en Codeforces, no en sus resultados en la "
                + "plataforma");
        Range requested = new Range(criteria.minDifficulty(), criteria.maxDifficulty());
        var problemset = suggestions.problemset();
        if (problemset.isEmpty()) {
            notices.add(CodeforcesSuggestions.UNAVAILABLE);
            return new RecommendationResult(null, List.of(), requested.min(), requested.max(), notices);
        }
        PractitionerProfile profile = profile(userId);
        boolean hasHandle = profile != null && profile.getCodeforcesHandle() != null
                && !profile.getCodeforcesHandle().isBlank();
        TeamSolvedService.TeamSolved solved = hasHandle ? teamSolvedService.solvedByMember(userId)
                : TeamSolvedService.TeamSolved.NONE;
        if (!hasHandle) {
            notices.add("El integrante no tiene un usuario de Codeforces en su perfil: no puedo excluir los problemas "
                    + "que ya resolvió");
        } else if (solved.reviewed() == 0) {
            notices.add("No pude consultar su historial de Codeforces: las propuestas pueden incluir problemas que ya "
                    + "resolvió");
        } else if (solved.partial()) {
            notices.add("Solo revisé sus " + TeamSolvedService.HISTORY_LIMIT + " envíos más recientes de Codeforces");
        }
        boolean requestedRange = requested.min() != null || requested.max() != null;
        Range range = requestedRange ? requested : memberRange(profile, solved, problemset.get(), notices);
        Set<Integer> assigned = assignmentService.findAssignedProblemsByTeamId(teamId).stream()
                .map(TeamAssignedProblem::problemId).collect(Collectors.toSet());
        var found = suggestions.suggest(problemset.get(),
                new CodeforcesSuggestions.Query(criteria.topic(), requested, range, solved, assigned), notices);
        if (found.excludedSolved()) {
            notices.add("Dejé fuera los problemas que ya resolvió");
        }
        return new RecommendationResult(null, found.problems(), range.min(), range.max(), notices, found.candidates());
    }

    /** Same order as a practitioner's own practice: rating, then what was solved, then the declared level. */
    private static Range memberRange(PractitionerProfile profile, TeamSolvedService.TeamSolved solved,
                                     List<CodeforcesProblem> problemset, List<String> notices) {
        String goal = profile == null ? null : profile.getGoal();
        // 0 is the column default for someone without a verified rating.
        if (profile != null && profile.getCodeforcesRating() != null && profile.getCodeforcesRating() > 0) {
            notices.add("Usé su rating de Codeforces como referencia de dificultad");
            return PracticeRecommendationService.window(profile.getCodeforcesRating(), goal);
        }
        Integer typical = PracticeRecommendationService.typicalRatingOf(problemset.stream()
                .filter(problem -> solved.solvers().containsKey(problem.code().toUpperCase(java.util.Locale.ROOT)))
                .map(CodeforcesProblem::rating));
        if (typical != null) {
            notices.add("Usé como referencia la dificultad típica de lo que resolvió en Codeforces");
            return PracticeRecommendationService.window(typical, goal);
        }
        PractitionerLevel level = profile == null ? null : profile.getCompetitiveLevel();
        if (level != null) {
            notices.add("No tengo su rating ni historial suficiente: recomiendo según su nivel declarado (" + level
                    + ")");
            return PracticeRecommendationService.window(PracticeRecommendationService.referenceOf(level), goal);
        }
        notices.add("No tengo su rating, historial ni nivel: las propuestas van de menor a mayor dificultad");
        return new Range(null, null);
    }

    private PractitionerProfile profile(Integer userId) {
        try {
            return profiles.requirePractitionerProfile(userId);
        } catch (NotFoundException missing) {
            return null;
        }
    }

    private static String flat(String name) {
        return name.strip().replaceAll("\\s+", " ");
    }

    private static String fold(String value) {
        return CodeforcesTopicTags.fold(flat(value));
    }
}
