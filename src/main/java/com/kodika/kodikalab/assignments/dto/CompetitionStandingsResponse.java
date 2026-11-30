package com.kodika.kodikalab.assignments.dto;

import com.kodika.kodikalab.assignments.AssignmentStatus;
import com.kodika.kodikalab.competitions.competition.CompetitionStatus;
import com.kodika.kodikalab.competitions.competition.PenaltyRule;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Clasificación de una competencia estilo Codeforces/ICPC: una fila por integrante activo y una celda por problema.
 * {@code frozen} indica que el congelamiento del tablero está vigente (la competencia no ha finalizado y se alcanzó
 * {@code freezeStartsAt}); {@code liveView} es {@code false} cuando el espectador ve los datos de los demás
 * integrantes recortados al instante del congelamiento (el coach responsable y el dueño de una fila ven lo real).
 */
public record CompetitionStandingsResponse(Integer competitionId, Integer teamId, String eventName,
                                           CompetitionStatus status, PenaltyRule penaltyRule, OffsetDateTime startsAt,
                                           OffsetDateTime endsAt, List<ProblemInfo> problems, List<Row> rows,
                                           boolean frozen, OffsetDateTime freezeStartsAt, boolean liveView) {

    public CompetitionStandingsResponse(Integer competitionId, Integer teamId, String eventName,
                                        CompetitionStatus status, PenaltyRule penaltyRule, OffsetDateTime startsAt,
                                        OffsetDateTime endsAt, List<ProblemInfo> problems, List<Row> rows) {
        this(competitionId, teamId, eventName, status, penaltyRule, startsAt, endsAt, problems, rows, false, null,
                true);
    }

    /** Columna del tablero: un problema asignado a la competencia, con el color de su globo ICPC. */
    public record ProblemInfo(Integer competitionProblemId, String letter, String title, Integer score,
                              String balloonColor) {
        public ProblemInfo(Integer competitionProblemId, String letter, String title, Integer score) {
            this(competitionProblemId, letter, title, score, null);
        }
    }

    /** Fila de un integrante; {@code position} se comparte entre empatados (1, 1, 3). */
    public record Row(Integer position, Integer userId, String fullName, Integer solved, Integer score,
                      Integer penaltyMinutes, List<Cell> cells) {
    }

    /**
     * Resultado de un integrante en un problema. {@code attempts} cuenta los intentos hasta el primer aceptado
     * (incluido) o todos si no lo resolvió; {@code minutes} va desde el inicio hasta ese aceptado y es nulo si no
     * lo resolvió. {@code result = FROZEN}: tiene intentos posteriores al congelamiento; se ve cuántos
     * ({@code attempts}) pero no su veredicto ni su minuto. {@code firstSolve}: es el primer aceptado de ese
     * problema entre todas las filas (los empatados al minuto lo comparten).
     */
    public record Cell(Integer competitionProblemId, String letter, AssignmentStatus result, Integer attempts,
                       Integer minutes, boolean firstSolve) {
        public Cell(Integer competitionProblemId, String letter, AssignmentStatus result, Integer attempts,
                    Integer minutes) {
            this(competitionProblemId, letter, result, attempts, minutes, false);
        }
    }
}
