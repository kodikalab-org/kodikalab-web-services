package com.kodika.kodikalab.knowledge;

import java.util.Locale;
import java.util.Optional;

/**
 * Nivel de un recurso o de un problema. Los recursos se etiquetan con un nivel; el rating de Codeforces de un problema
 * ({@code Problem.difficultyRating}) se traduce: menos de 1200 es PRINCIPIANTE, de 1200 a 1699 INTERMEDIO y desde 1700
 * AVANZADO.
 */
public enum DifficultyLevel {
    PRINCIPIANTE,
    INTERMEDIO,
    AVANZADO;

    public static final int INTERMEDIATE_FROM = 1200;
    public static final int ADVANCED_FROM = 1700;

    public static DifficultyLevel fromRating(int rating) {
        if (rating < INTERMEDIATE_FROM) {
            return PRINCIPIANTE;
        }
        return rating < ADVANCED_FROM ? INTERMEDIO : AVANZADO;
    }

    /** Nivel de un valor de dificultad de un problema (un rating numérico); vacío si no es un número. */
    public static Optional<DifficultyLevel> fromProblemDifficulty(String value) {
        if (value == null || !value.strip().matches("\\d{1,5}")) {
            return Optional.empty();
        }
        return Optional.of(fromRating(Integer.parseInt(value.strip())));
    }

    /** Valor exacto de la API (sin distinguir mayúsculas); vacío si no es un nivel. */
    public static Optional<DifficultyLevel> parse(String value) {
        if (value == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(valueOf(value.strip().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
