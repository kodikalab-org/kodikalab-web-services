package com.kodika.kodikalab.competitions.competition.dto;

import com.kodika.kodikalab.competitions.competition.CompetitionAccessType;
import com.kodika.kodikalab.competitions.competition.CompetitionStatus;
import com.kodika.kodikalab.competitions.competition.PenaltyRule;
import java.time.OffsetDateTime;

/** Competencia de un equipo en el listado, con la cantidad de problemas asignados. Nunca incluye la clave de acceso. */
public record CompetitionListItem(Integer id, String eventName, String description, CompetitionAccessType accessType,
                                  PenaltyRule penaltyRule, Integer durationMinutes, Integer scoreboardFreezeMinutes,
                                  CompetitionStatus status, OffsetDateTime startsAt, OffsetDateTime endsAt,
                                  Long problemsCount, boolean requiresKey, boolean hasAccess) {
    /** Sin datos de acceso (se completan al listar): una competencia pública no pide clave. */
    public CompetitionListItem(Integer id, String eventName, String description, CompetitionAccessType accessType,
                               PenaltyRule penaltyRule, Integer durationMinutes, Integer scoreboardFreezeMinutes,
                               CompetitionStatus status, OffsetDateTime startsAt, OffsetDateTime endsAt,
                               Long problemsCount) {
        this(id, eventName, description, accessType, penaltyRule, durationMinutes, scoreboardFreezeMinutes, status,
                startsAt, endsAt, problemsCount, accessType == CompetitionAccessType.PRIVADO_PASS,
                accessType != CompetitionAccessType.PRIVADO_PASS);
    }

    public CompetitionListItem withAccess(boolean hasAccess) {
        return new CompetitionListItem(id, eventName, description, accessType, penaltyRule, durationMinutes,
                scoreboardFreezeMinutes, status, startsAt, endsAt, problemsCount,
                accessType == CompetitionAccessType.PRIVADO_PASS, hasAccess);
    }
}
