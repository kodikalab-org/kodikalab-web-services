package com.kodika.kodikalab.competitions.problemresolution.dto;

import java.time.OffsetDateTime;

/** What has to be looked up on Codeforces to verify one assigned problem. */
public record CodeforcesTarget(String handle, int contestId, String index, OffsetDateTime since) {
}
