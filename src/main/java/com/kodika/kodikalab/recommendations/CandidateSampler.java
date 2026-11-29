package com.kodika.kodikalab.recommendations;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntUnaryOperator;
import org.springframework.stereotype.Component;

/**
 * Da variedad sin perder la cobertura del rango: parte una lista ordenada en tantos tramos como elementos se piden y
 * toma uno al azar de cada tramo. El orden se conserva y una lista corta se devuelve completa.
 */
@Component
public class CandidateSampler {
    /** Recibe el tamaño del tramo y devuelve la posición elegida dentro de él. */
    private final IntUnaryOperator choice;

    public CandidateSampler() {
        this(size -> ThreadLocalRandom.current().nextInt(size));
    }

    CandidateSampler(IntUnaryOperator choice) {
        this.choice = choice;
    }

    /** Always takes the first element of each slice, for predictable tests. */
    public static CandidateSampler first() {
        return new CandidateSampler(size -> 0);
    }

    <T> List<T> spread(List<T> ordered, int count) {
        if (ordered.size() <= count) {
            return List.copyOf(ordered);
        }
        List<T> picked = new ArrayList<>(count);
        for (int slice = 0; slice < count; slice++) {
            int from = (int) ((long) slice * ordered.size() / count);
            int to = (int) ((long) (slice + 1) * ordered.size() / count);
            picked.add(ordered.get(from + choice.applyAsInt(to - from)));
        }
        return picked;
    }
}
