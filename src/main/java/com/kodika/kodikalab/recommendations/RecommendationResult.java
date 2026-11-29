package com.kodika.kodikalab.recommendations;

import com.kodika.kodikalab.analytics.dto.TeamTopicReportResponse;
import java.util.List;

/**
 * Propuestas agrupadas por tema y ordenadas por dificultad. {@code problems} es la selección por defecto de Java y
 * {@code candidates}, que la incluye, es de donde se puede elegir. {@code minDifficulty} y {@code maxDifficulty} son
 * el rango aplicado ({@code null} si no hubo ninguno) y {@code notices} explica lo que limita el resultado.
 */
public record RecommendationResult(TeamTopicReportResponse report, List<ProblemRecommendation> problems,
                                   Integer minDifficulty, Integer maxDifficulty, List<String> notices,
                                   List<ProblemRecommendation> candidates) {
    public RecommendationResult {
        problems = List.copyOf(problems);
        notices = List.copyOf(notices);
        candidates = List.copyOf(candidates);
    }

    public RecommendationResult(TeamTopicReportResponse report, List<ProblemRecommendation> problems,
                                Integer minDifficulty, Integer maxDifficulty, List<String> notices) {
        this(report, problems, minDifficulty, maxDifficulty, notices, problems);
    }
}
