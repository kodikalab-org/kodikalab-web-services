package com.kodika.kodikalab.competitions.problemresolution.dto;

/** Outcome of storing the Codeforces submissions of one assigned problem. */
public record CodeforcesImport(Integer membershipId, int found, int imported, int updated, boolean pending) {
}
