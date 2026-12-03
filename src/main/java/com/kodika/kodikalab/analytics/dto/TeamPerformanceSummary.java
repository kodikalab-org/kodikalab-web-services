package com.kodika.kodikalab.analytics.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Resumen del desempeño de un equipo para su coach (US-17), construido solo con datos registrados. Nunca contiene
 * conclusiones sin sustento: lo que falta se lista en {@code unavailable} y lo que tiene poca evidencia en
 * {@code needsEvidence}.
 *
 * @param status        {@code OK}, {@code LIMITED_ACTIVITY} (hay datos pero bajo los umbrales de evidencia) o
 *                      {@code NO_DATA} (no hay base para concluir nada)
 * @param strengths     temas con buen desempeño y su evidencia
 * @param toReinforce   temas por reforzar y su evidencia
 * @param confirmed     observaciones que superan los umbrales de evidencia
 * @param needsEvidence observaciones que requieren más actividad registrada para confirmarse
 * @param unavailable   información que no se pudo obtener o que no existe todavía
 */
public record TeamPerformanceSummary(Integer teamId, String teamName, OffsetDateTime generatedAt, Period period,
                                     Status status, Metrics metrics, List<TopicInsight> strengths,
                                     List<TopicInsight> toReinforce, List<String> confirmed,
                                     List<String> needsEvidence, List<String> unavailable) {
    public TeamPerformanceSummary {
        strengths = List.copyOf(strengths);
        toReinforce = List.copyOf(toReinforce);
        confirmed = List.copyOf(confirmed);
        needsEvidence = List.copyOf(needsEvidence);
        unavailable = List.copyOf(unavailable);
    }

    public enum Status {
        OK, LIMITED_ACTIVITY, NO_DATA
    }

    /** Rango de las competencias finalizadas consideradas; nulo si no hay ninguna. */
    public record Period(OffsetDateTime from, OffsetDateTime to) {
    }

    /** {@code completionRate} es un porcentaje 0-100 (nulo si no hay problemas asignados). */
    public record Metrics(int activeMembers, int assignedProblems, int solvedProblems, BigDecimal completionRate,
                          int contestsFinished, LastContest lastContest) {
    }

    /** {@code bestPosition}: posición del resultado oficial confirmado; nulo si no se registró. */
    public record LastContest(String name, OffsetDateTime endedAt, Integer bestPosition) {
    }

    public record TopicInsight(String topic, String evidence) {
    }
}
