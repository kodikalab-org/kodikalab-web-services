package com.kodika.kodikalab.competitions.competition.dto;

import com.kodika.kodikalab.competitions.competition.CompetitionStatus;
import java.time.OffsetDateTime;

/** Estado registrado y horario de una competencia. */
public record CompetitionTimetable(Integer id, CompetitionStatus status, OffsetDateTime startsAt,
                                   OffsetDateTime endsAt) {
}
