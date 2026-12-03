package com.kodika.kodikalab.competitions.competition;

import java.time.OffsetDateTime;

/**
 * Regla única del congelamiento del marcador: desde {@code endsAt - scoreboardFreezeMinutes} y hasta que la
 * competencia esté FINALIZADA, quien no es el coach ni el dueño de unos datos no ve lo enviado desde ese instante.
 */
public final class ScoreboardFreeze {
    private ScoreboardFreeze() {
    }

    /** Instante desde el que se congela el marcador, o {@code null} si la competencia no congela. */
    public static OffsetDateTime start(OffsetDateTime endsAt, Integer freezeMinutes) {
        if (freezeMinutes == null || freezeMinutes <= 0 || endsAt == null) {
            return null;
        }
        return endsAt.minusMinutes(freezeMinutes);
    }

    /** El congelamiento está vigente: hay instante de congelamiento, no finalizó y ya se alcanzó. */
    public static boolean inForce(CompetitionStatus status, OffsetDateTime freezeStart, OffsetDateTime now) {
        return freezeStart != null && status != CompetitionStatus.FINALIZADA && !now.isBefore(freezeStart);
    }

    /** Un envío queda oculto si se hizo desde el congelamiento (sin fecha cuenta como anterior). */
    public static boolean hides(OffsetDateTime submittedAt, OffsetDateTime freezeStart) {
        return submittedAt != null && freezeStart != null && !submittedAt.isBefore(freezeStart);
    }
}
