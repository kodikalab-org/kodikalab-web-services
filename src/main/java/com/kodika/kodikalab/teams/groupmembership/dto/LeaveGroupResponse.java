package com.kodika.kodikalab.teams.groupmembership.dto;

import com.kodika.kodikalab.teams.groupmembership.GroupMembership;
import com.kodika.kodikalab.teams.groupmembership.MembershipStatus;
import java.time.OffsetDateTime;

/** Resultado de salir de un grupo: la membresía queda RETIRADO y su cupo se libera. */
public record LeaveGroupResponse(
        String message,
        Integer membershipId,
        Integer groupId,
        MembershipStatus status,
        OffsetDateTime leftAt
) {
    public static LeaveGroupResponse from(GroupMembership membership) {
        return new LeaveGroupResponse(
                "Saliste del grupo correctamente",
                membership.getId(),
                membership.getGroup().getId(),
                membership.getStatus(),
                membership.getLeftAt()
        );
    }
}
