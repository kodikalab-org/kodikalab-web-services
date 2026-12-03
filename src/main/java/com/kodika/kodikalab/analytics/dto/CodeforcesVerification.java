package com.kodika.kodikalab.analytics.dto;

/** Result of verifying one assigned problem against the practitioner's Codeforces submissions. */
public record CodeforcesVerification(String handle, int found, int imported, int updated, boolean pending,
                                     TeamProgressResponse progress) {
}
