package com.kodika.kodikalab.competitions.competitionaccess;

import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CompetitionAccessRepository extends JpaRepository<CompetitionAccess, Integer> {
    boolean existsByCompetitionIdAndUserId(Integer competitionId, Integer userId);

    @Query("select a.competition.id from CompetitionAccess a where a.user.id = :userId")
    Set<Integer> findCompetitionIdsByUserId(@Param("userId") Integer userId);
}
