package com.kodika.kodikalab.competitions.competition;

import java.time.OffsetDateTime;

/** Estado de competencia.estado. */
public enum CompetitionStatus {
    PROGRAMADA,
    EN_CURSO,
    FINALIZADA;

    /** El ciclo de vida solo avanza un paso a la vez: PROGRAMADA, EN_CURSO, FINALIZADA; nunca retrocede ni se salta uno. */
    public boolean canAdvanceTo(CompetitionStatus target) {
        return switch (this) {
            case PROGRAMADA -> target == EN_CURSO;
            case EN_CURSO -> target == FINALIZADA;
            case FINALIZADA -> false;
        };
    }

    /**
     * Estado que corresponde según el horario: PROGRAMADA pasa a EN_CURSO desde su inicio y EN_CURSO pasa a FINALIZADA
     * cuando llega su fin. Solo avanza, así que respeta un inicio o un cierre que el coach adelantó. Es la única regla
     * del cambio automático.
     */
    public CompetitionStatus following(OffsetDateTime startsAt, OffsetDateTime endsAt, OffsetDateTime now) {
        CompetitionStatus status = this;
        if (status == PROGRAMADA && reached(startsAt, now)) {
            status = EN_CURSO;
        }
        if (status == EN_CURSO && reached(endsAt, now)) {
            status = FINALIZADA;
        }
        return status;
    }

    private static boolean reached(OffsetDateTime instant, OffsetDateTime now) {
        return instant != null && !now.isBefore(instant);
    }
}
