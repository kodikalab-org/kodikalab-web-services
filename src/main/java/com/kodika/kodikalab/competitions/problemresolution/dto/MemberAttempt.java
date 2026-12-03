package com.kodika.kodikalab.competitions.problemresolution.dto;

import com.kodika.kodikalab.competitions.problemresolution.Verdict;
import java.time.OffsetDateTime;

/** Intento de resolución de un integrante sobre un problema asignado. */
public record MemberAttempt(Integer resolutionId, Integer competitionProblemId, Verdict verdict, String language,
                            OffsetDateTime submittedAt, String evidenceUrl, Long externalSubmissionId,
                            String externalVerdict, Integer passedTests) {

    /** An attempt declared by hand, without detail from an external judge. */
    public MemberAttempt(Integer resolutionId, Integer competitionProblemId, Verdict verdict, String language,
                         OffsetDateTime submittedAt, String evidenceUrl) {
        this(resolutionId, competitionProblemId, verdict, language, submittedAt, evidenceUrl, null, null, null);
    }
}
