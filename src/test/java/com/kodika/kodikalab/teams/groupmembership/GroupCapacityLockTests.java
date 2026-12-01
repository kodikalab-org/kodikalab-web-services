package com.kodika.kodikalab.teams.groupmembership;

import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.profiles.coach.CoachProfile;
import com.kodika.kodikalab.profiles.practitioner.PractitionerProfileService;
import com.kodika.kodikalab.teams.studygroup.GroupJoinState;
import com.kodika.kodikalab.teams.studygroup.GroupStatus;
import com.kodika.kodikalab.teams.studygroup.GroupVisibility;
import com.kodika.kodikalab.teams.studygroup.StudyGroup;
import com.kodika.kodikalab.teams.studygroup.StudyGroupRepository;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** El cupo se cuenta con la fila del grupo bloqueada, para que dos aceptaciones simultáneas no lo excedan. */
class GroupCapacityLockTests {

    @Test
    void acceptingARequestLocksTheGroupRowBeforeCountingTheActiveMembers() {
        GroupMembershipRepository memberships = mock(GroupMembershipRepository.class);
        StudyGroupRepository groups = mock(StudyGroupRepository.class);
        CurrentUserResolver resolver = mock(CurrentUserResolver.class);
        GroupMembershipServiceImpl service = new GroupMembershipServiceImpl(memberships, groups,
                mock(PractitionerProfileService.class), resolver, new InvitationCodeAttemptLimiter());

        User coachUser = new User();
        coachUser.setId(1);
        coachUser.setRole(Role.COACH);
        CoachProfile coach = new CoachProfile();
        coach.setUser(coachUser);
        coach.setUserId(1);
        StudyGroup group = new StudyGroup();
        group.setId(10);
        group.setCoach(coach);
        group.setStatus(GroupStatus.ACTIVO);
        group.setVisibility(GroupVisibility.PUBLICO);
        group.setMaxCapacity(3);
        GroupMembership pending = new GroupMembership();
        pending.setId(5);
        pending.setGroup(group);
        pending.setStatus(MembershipStatus.PENDIENTE);

        when(resolver.currentUser()).thenReturn(coachUser);
        when(groups.findById(10)).thenReturn(Optional.of(group));
        when(groups.findForUpdate(10)).thenReturn(Optional.of(group));
        when(groups.findJoinState(10)).thenReturn(Optional.of(
                new GroupJoinState(group.getStatus(), group.getMaxCapacity())));
        when(memberships.findById(5)).thenReturn(Optional.of(pending));
        when(memberships.save(pending)).thenReturn(pending);

        service.reviewRequest(10, 5, MembershipDecision.ACEPTAR, null);

        InOrder order = inOrder(groups, memberships);
        order.verify(groups).findForUpdate(10);
        order.verify(groups).findJoinState(10);
        order.verify(memberships).countByGroupIdAndStatus(10, MembershipStatus.ACTIVO);
    }
}
