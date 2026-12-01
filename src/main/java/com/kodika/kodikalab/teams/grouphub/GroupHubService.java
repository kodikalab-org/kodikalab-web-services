package com.kodika.kodikalab.teams.grouphub;

import com.kodika.kodikalab.analytics.TeamRankingService;
import com.kodika.kodikalab.analytics.dto.TeamRankingResponse;
import com.kodika.kodikalab.analytics.dto.TeamRankingResponse.MemberStanding;
import com.kodika.kodikalab.teams.groupmembership.GroupMembership;
import com.kodika.kodikalab.teams.groupmembership.GroupMembershipRepository;
import com.kodika.kodikalab.teams.groupmembership.MembershipStatus;
import com.kodika.kodikalab.teams.studygroup.StudyGroupService;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Integrantes del grupo para el hub, con su posición del ranking. Vive aparte de
 * {@code GroupMembershipService} porque {@link TeamRankingService} ya depende de él.
 */
@Service
public class GroupHubService {

    private final StudyGroupService studyGroupService;
    private final TeamRankingService rankingService;
    private final GroupMembershipRepository membershipRepository;

    public GroupHubService(
            StudyGroupService studyGroupService,
            TeamRankingService rankingService,
            GroupMembershipRepository membershipRepository) {
        this.studyGroupService = studyGroupService;
        this.rankingService = rankingService;
        this.membershipRepository = membershipRepository;
    }

    /**
     * Integrantes activos ordenados por posición. Solo los ve el coach responsable o un integrante ACTIVO del
     * grupo. El orden y los empates salen del ranking existente; si el grupo aún no tiene actividad, todos
     * comparten la posición 1 con 0 problemas, igual que un empate en cero.
     */
    @Transactional(readOnly = true)
    public List<GroupMemberResponse> getMembers(Integer groupId) {
        studyGroupService.requireAccessibleTeam(groupId);

        Map<Integer, MemberStanding> standings = new HashMap<>();
        TeamRankingResponse ranking = rankingService.getRanking(groupId);
        for (MemberStanding standing : ranking.members()) {
            standings.put(standing.membershipId(), standing);
        }

        return membershipRepository.findByGroupIdAndStatus(groupId, MembershipStatus.ACTIVO).stream()
                .map(membership -> toResponse(membership, standings.get(membership.getId())))
                .sorted(Comparator.comparingInt(GroupMemberResponse::position)
                        .thenComparing(GroupMemberResponse::fullName, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    private static GroupMemberResponse toResponse(GroupMembership membership, MemberStanding standing) {
        var practitioner = membership.getPractitioner();
        return new GroupMemberResponse(
                membership.getId(),
                practitioner.getUserId(),
                practitioner.getUser().getFullName(),
                practitioner.getCodeforcesHandle(),
                standing == null ? 0 : standing.acceptedProblems(),
                standing == null ? 1 : standing.position(),
                membership.getJoinedAt()
        );
    }
}
