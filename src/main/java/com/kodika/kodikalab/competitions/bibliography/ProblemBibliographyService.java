package com.kodika.kodikalab.competitions.bibliography;

import com.kodika.kodikalab.common.exception.ConstraintViolations;
import com.kodika.kodikalab.common.exception.FieldConflictException;
import com.kodika.kodikalab.competitions.bibliography.dto.BibliographyEntry;
import com.kodika.kodikalab.competitions.competitionproblem.CompetitionProblem;
import com.kodika.kodikalab.users.User;
import jakarta.persistence.EntityManager;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Datos de {@code bibliografia_problema}. Recibe datos ya autorizados y validados. */
@Service
public class ProblemBibliographyService {
    private final ProblemBibliographyRepository repository;
    private final EntityManager entityManager;

    public ProblemBibliographyService(ProblemBibliographyRepository repository, EntityManager entityManager) {
        this.repository = repository;
        this.entityManager = entityManager;
    }

    /** Entradas de las asignaciones indicadas, en el orden en que se agregaron. */
    @Transactional(readOnly = true)
    public List<BibliographyEntry> findByAssignmentIds(Collection<Integer> competitionProblemIds) {
        if (competitionProblemIds.isEmpty()) {
            return List.of();
        }
        return repository.findByCompetitionProblem_IdInOrderByIdAsc(competitionProblemIds).stream()
                .map(ProblemBibliographyService::entry).toList();
    }

    @Transactional
    public BibliographyEntry add(Integer competitionProblemId, String title, String url, UUID documentId,
                                 Integer userId) {
        ProblemBibliography row = new ProblemBibliography();
        row.setCompetitionProblem(entityManager.getReference(CompetitionProblem.class, competitionProblemId));
        row.setTitle(title);
        row.setUrl(url);
        row.setDocumentId(documentId);
        row.setCreatedBy(entityManager.getReference(User.class, userId));
        row.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        try {
            return entry(repository.saveAndFlush(row));
        } catch (DataIntegrityViolationException exception) {
            if (ConstraintViolations.isUniqueViolationOf(exception, "uq_bibliografia_problema")) {
                throw new FieldConflictException("Ese enlace ya está en la bibliografía del problema",
                        Map.of("url", "El enlace ya fue agregado"));
            }
            throw exception;
        }
    }

    /** {@code false} si la asignación no tiene una entrada con ese id. */
    @Transactional
    public boolean remove(Integer competitionProblemId, Integer entryId) {
        var row = repository.findByIdAndCompetitionProblem_Id(entryId, competitionProblemId);
        row.ifPresent(repository::delete);
        return row.isPresent();
    }

    private static BibliographyEntry entry(ProblemBibliography row) {
        return new BibliographyEntry(row.getId(), row.getCompetitionProblem().getId(), row.getTitle(), row.getUrl(),
                row.getDocumentId(), row.getCreatedAt());
    }
}
