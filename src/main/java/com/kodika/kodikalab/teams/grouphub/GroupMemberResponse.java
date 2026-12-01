package com.kodika.kodikalab.teams.grouphub;

import java.time.OffsetDateTime;

/**
 * Integrante activo en el hub del grupo: nombre, handle de Codeforces y posición en el ranking.
 * Nunca incluye el correo ni otros datos personales.
 */
public record GroupMemberResponse(
        Integer membershipId,
        Integer userId,
        String fullName,
        String codeforcesHandle,
        int acceptedProblems,
        int position,
        OffsetDateTime joinedAt
) {
}
