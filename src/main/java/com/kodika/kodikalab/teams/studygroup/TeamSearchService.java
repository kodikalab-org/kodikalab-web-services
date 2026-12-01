package com.kodika.kodikalab.teams.studygroup;

import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.teams.groupmembership.GroupMembershipRepository;
import com.kodika.kodikalab.teams.groupmembership.MembershipStatus;
import com.kodika.kodikalab.teams.studygroup.dto.StudyGroupResponse;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.UserStatus;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TeamSearchService {
    private final CurrentUserResolver currentUser;
    private final StudyGroupService groups;
    private final GroupMembershipRepository memberships;

    public TeamSearchService(CurrentUserResolver currentUser, StudyGroupService groups,
                             GroupMembershipRepository memberships) {
        this.currentUser = currentUser;
        this.groups = groups;
        this.memberships = memberships;
    }

    @Transactional(readOnly = true)
    public List<Match> search(TeamSearchCriteria criteria) {
        var user = currentUser.currentUser();
        if (user.getStatus() != UserStatus.ACTIVO || user.getRole() != Role.PRACTICANTE
                || user.getId() == null || user.getId() <= 0) {
            throw new ForbiddenException("Solo un practicante activo puede buscar equipos con el asistente");
        }
        if (criteria == null || !criteria.bounded() || !criteria.missing().isEmpty()) {
            throw new IllegalArgumentException("Complete o aclare los criterios antes de consultar equipos");
        }
        var available = groups.getAvailableGroups();
        Set<Integer> excluded = new HashSet<>();
        for (var membership : memberships.findByPractitionerUserIdWithGroup(user.getId())) {
            if (Set.of(MembershipStatus.ACTIVO, MembershipStatus.PENDIENTE,
                    MembershipStatus.ACLARACION_SOLICITADA, MembershipStatus.EXPULSADO).contains(membership.getStatus())) {
                excluded.add(membership.getGroup().getId());
            }
        }
        Map<Integer, Long> active = new HashMap<>();
        if (!available.isEmpty()) {
            for (var count : memberships.countActiveAndPendingByGroupIds(available.stream().map(StudyGroup::getId).toList())) {
                if (count.status() == MembershipStatus.ACTIVO) active.put(count.groupId(), count.total());
            }
        }
        List<Match> result = new ArrayList<>();
        for (StudyGroup group : available) {
            if (group.getStatus() != GroupStatus.ACTIVO || excluded.contains(group.getId())
                    || (group.getVisibility() != GroupVisibility.PUBLICO && group.getVisibility() != GroupVisibility.PROTEGIDO)
                    || group.getMaxCapacity() == null || group.getMaxCapacity() <= active.getOrDefault(group.getId(), 0L)) {
                continue;
            }
            List<String> differences = new ArrayList<>();
            if (!criteria.anyAvailability()) compare("Disponibilidad", criteria.availability(), group.getSessionSchedule(),
                    TeamSearchMatcher.sameSchedule(criteria.availability(), group.getSessionSchedule()), differences);
            if (!criteria.anyLevel()) compare("Nivel", criteria.level(), group.getExpectedLevel(),
                    TeamSearchMatcher.sameLevel(criteria.level(), group.getExpectedLevel()), differences);
            for (String preference : criteria.preferences()) {
                if (!TeamSearchMatcher.mentionsPreference(preference, group.getName(), group.getDescription())) {
                    differences.add("Preferencia no verificable con los datos del grupo: " + preference);
                }
            }
            result.add(new Match(StudyGroupResponse.from(group, active.getOrDefault(group.getId(), 0L)), differences));
        }
        result.sort(Comparator.comparingInt((Match m) -> m.differences().size())
                .thenComparing(m -> m.group().groupId()));
        return List.copyOf(result);
    }

    private static void compare(String criterion, String wanted, String actual, boolean matches, List<String> differences) {
        if (actual == null || actual.isBlank()) {
            differences.add(criterion + " no verificable: el grupo no tiene ese dato");
        } else if (!matches) {
            differences.add(criterion + " sin coincidencia verificable. Solicitado: " + wanted + "; grupo: " + actual);
        }
    }

    public record Match(StudyGroupResponse group, List<String> differences) {
        public Match { differences = List.copyOf(differences); }
    }
}
