package com.kodika.kodikalab.assignments.dto;

import com.kodika.kodikalab.competitions.bibliography.dto.BibliographyEntry;
import java.util.List;

/** Bibliografía de los problemas de una competencia; solo aparecen los problemas que tienen alguna entrada. */
public record CompetitionBibliographyResponse(Integer competitionId, List<Item> items) {
    public record Item(Integer competitionProblemId, List<BibliographyEntry> entries) {
    }
}
