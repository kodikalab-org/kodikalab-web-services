package com.kodika.kodikalab.assignments.dto;

import com.kodika.kodikalab.competitions.bibliography.dto.BibliographyEntry;
import java.util.List;

/** Bibliografía de un problema asignado; {@code canEdit} indica si quien consulta es el coach responsable. */
public record AssignmentBibliographyResponse(Integer competitionProblemId, List<BibliographyEntry> entries,
                                             boolean canEdit) {
}
