package com.kodika.kodikalab.competitions.problemresolution.dto;

import com.kodika.kodikalab.competitions.problemresolution.Verdict;

import com.kodika.kodikalab.competitions.competition.CompetitionStatus;
import com.kodika.kodikalab.competitions.problemresolution.Verdict;
import java.time.OffsetDateTime;

public record TeamResolutionData(Integer resolutionId, Integer membershipId, Integer membershipTeamId,
                                 Integer competitionProblemId, Integer competitionId, Integer competitionTeamId,
                                 Integer problemId, Verdict verdict, OffsetDateTime submittedAt,
                                 CompetitionStatus competitionStatus, OffsetDateTime competitionEndsAt,
                                 Integer scoreboardFreezeMinutes) {
    /** Sin datos de congelamiento (no se consultan o no aplican). */
    public TeamResolutionData(Integer resolutionId, Integer membershipId, Integer membershipTeamId,
                              Integer competitionProblemId, Integer competitionId, Integer competitionTeamId,
                              Integer problemId, Verdict verdict) {
        this(resolutionId, membershipId, membershipTeamId, competitionProblemId, competitionId, competitionTeamId,
                problemId, verdict, null, null, null, null);
    }
}
