package com.kodika.kodikalab.competitions.competition;

import com.kodika.kodikalab.competitions.competition.dto.CompetitionListItem;
import com.kodika.kodikalab.competitions.competition.dto.CompetitionTimetable;
import jakarta.persistence.LockModeType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CompetitionRepository extends JpaRepository<Competition, Integer> {
    boolean existsByGroupIdAndEventNameIgnoreCaseAndStartsAt(Integer groupId, String eventName,
                                                             OffsetDateTime startsAt);

    /** Bloquea la fila para serializar las asignaciones de problemas de una misma competencia. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Competition c where c.id = :id")
    Optional<Competition> findForUpdate(@Param("id") Integer id);

    /**
     * Competencias cuyo horario ya alcanzó un estado posterior al registrado. Devuelve datos y no entidades, para no
     * dejar en la sesión de persistencia un estado anterior al cambio. El orden fijo evita bloqueos cruzados.
     */
    @Query("""
            select new com.kodika.kodikalab.competitions.competition.dto.CompetitionTimetable(
                c.id, c.status, c.startsAt, c.endsAt)
            from Competition c
            where (c.status = com.kodika.kodikalab.competitions.competition.CompetitionStatus.PROGRAMADA
                    and c.startsAt <= :now)
                or (c.status = com.kodika.kodikalab.competitions.competition.CompetitionStatus.EN_CURSO
                    and c.endsAt <= :now)
            order by c.id
            """)
    List<CompetitionTimetable> findDueBySchedule(@Param("now") OffsetDateTime now);

    /** Cambia el estado solo si sigue siendo el leído: nunca pisa ni revierte un cambio simultáneo. */
    @Modifying
    @Query("update Competition c set c.status = :next where c.id = :id and c.status = :current")
    int advanceStatus(@Param("id") Integer id, @Param("current") CompetitionStatus current,
                      @Param("next") CompetitionStatus next);

    /** Competencias del equipo con su cantidad de problemas asignados; la más reciente primero. */
    @Query("""
            select new com.kodika.kodikalab.competitions.competition.dto.CompetitionListItem(
                c.id, c.eventName, c.description, c.accessType, c.penaltyRule, c.durationMinutes,
                c.scoreboardFreezeMinutes, c.status, c.startsAt, c.endsAt,
                (select count(cp) from CompetitionProblem cp where cp.competition = c))
            from Competition c
            where c.group.id = :teamId
            order by c.startsAt desc, c.id desc
            """)
    List<CompetitionListItem> findListItemsByTeamId(@Param("teamId") Integer teamId);
}
