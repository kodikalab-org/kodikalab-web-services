package com.kodika.kodikalab.competitions.problemresolution;

import java.util.Set;

/** Translation of Codeforces verdicts to the platform ones. */
public final class CodeforcesVerdicts {
    /** Failures that ICPC style standings do not penalize on Codeforces. */
    private static final Set<String> WITHOUT_PENALTY = Set.of("COMPILATION_ERROR", "SKIPPED");

    private CodeforcesVerdicts() {
    }

    public static Verdict toVerdict(String codeforces) {
        if (codeforces == null) {
            return Verdict.PENDIENTE;
        }
        return switch (codeforces) {
            case "OK" -> Verdict.ACCEPTED;
            case "WRONG_ANSWER" -> Verdict.WRONG_ANSWER;
            case "TIME_LIMIT_EXCEEDED" -> Verdict.TLE;
            case "MEMORY_LIMIT_EXCEEDED" -> Verdict.MLE;
            case "TESTING", "SUBMITTED" -> Verdict.PENDIENTE;
            default -> Verdict.ERROR;
        };
    }

    public static boolean penalizes(String codeforces) {
        return codeforces == null || !WITHOUT_PENALTY.contains(codeforces);
    }
}
