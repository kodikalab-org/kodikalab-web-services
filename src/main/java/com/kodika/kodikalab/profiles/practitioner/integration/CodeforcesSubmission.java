package com.kodika.kodikalab.profiles.practitioner.integration;

public record CodeforcesSubmission(long creationTimeSeconds, Integer contestId, String index,
                                   Integer rating, String verdict, Long id, Integer passedTestCount,
                                   String programmingLanguage, Integer timeConsumedMillis,
                                   Long memoryConsumedBytes) {

    /** The fields the statistics need; the judging detail is only used to verify a solution. */
    public CodeforcesSubmission(long creationTimeSeconds, Integer contestId, String index, Integer rating,
                                String verdict) {
        this(creationTimeSeconds, contestId, index, rating, verdict, null, null, null, null, null);
    }
}
