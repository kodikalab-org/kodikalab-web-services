package com.kodika.kodikalab.competitions.competition;

import java.time.Clock;
import java.time.OffsetDateTime;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Guarda los cambios de estado que el horario ya produjo. No hay tarea programada: se aplica antes de atender una
 * petición que puede consultar o usar el estado (ver {@link CompetitionScheduleWebConfig}), en una transacción propia
 * y corta, de modo que las lecturas de solo lectura no escriben.
 */
@Service
public class CompetitionSchedule {
    private final CompetitionRepository repository;
    private final Clock clock;

    @Autowired
    public CompetitionSchedule(CompetitionRepository repository) {
        this(repository, Clock.systemUTC());
    }

    CompetitionSchedule(CompetitionRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void apply() {
        OffsetDateTime now = OffsetDateTime.now(clock);
        for (var due : repository.findDueBySchedule(now)) {
            CompetitionStatus next = due.status().following(due.startsAt(), due.endsAt(), now);
            if (next != due.status()) {
                repository.advanceStatus(due.id(), due.status(), next);
            }
        }
    }
}
