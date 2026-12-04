package com.kodika.kodikalab.competitions.bibliography;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProblemBibliographyRepository extends JpaRepository<ProblemBibliography, Integer> {
    List<ProblemBibliography> findByCompetitionProblem_IdInOrderByIdAsc(Collection<Integer> competitionProblemIds);

    Optional<ProblemBibliography> findByIdAndCompetitionProblem_Id(Integer id, Integer competitionProblemId);
}
