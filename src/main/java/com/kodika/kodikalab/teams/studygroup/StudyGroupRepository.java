package com.kodika.kodikalab.teams.studygroup;

import com.kodika.kodikalab.teams.studygroup.dto.StudyGroupSummary;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StudyGroupRepository extends JpaRepository<StudyGroup, Integer> {

    List<StudyGroup> findByStatusOrderByIdAsc(GroupStatus status);

    /** Busca el grupo por su código de invitación (único, 12 caracteres en mayúsculas). */
    Optional<StudyGroup> findByInvitationCode(String invitationCode);

    /** Grupos que creó el coach, de cualquier estado. */
    @Query("select g from StudyGroup g where g.coach.userId = :coachUserId order by g.id")
    List<StudyGroup> findByCoachUserId(@Param("coachUserId") Integer coachUserId);

    @Query("""
            select new com.kodika.kodikalab.teams.studygroup.dto.StudyGroupSummary(g.id, c.userId)
            from StudyGroup g left join g.coach c
            where g.id = :teamId
            """)
    Optional<StudyGroupSummary> findSummaryById(@Param("teamId") Integer teamId);

    /** El grupo con su fila bloqueada, para contar el cupo sin que otra aceptación lo exceda a la vez. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from StudyGroup g where g.id = :groupId")
    Optional<StudyGroup> findForUpdate(@Param("groupId") Integer groupId);

    /** Estado y cupo vigentes en la base; se lee tras bloquear la fila, sin pasar por el contexto de persistencia. */
    @Query("select new com.kodika.kodikalab.teams.studygroup.GroupJoinState(g.status, g.maxCapacity) "
            + "from StudyGroup g where g.id = :groupId")
    Optional<GroupJoinState> findJoinState(@Param("groupId") Integer groupId);
}
