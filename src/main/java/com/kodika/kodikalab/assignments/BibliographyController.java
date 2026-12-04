package com.kodika.kodikalab.assignments;

import com.kodika.kodikalab.assignments.dto.AssignmentBibliographyResponse;
import com.kodika.kodikalab.assignments.dto.BibliographyRequest;
import com.kodika.kodikalab.assignments.dto.CompetitionBibliographyResponse;
import com.kodika.kodikalab.competitions.bibliography.dto.BibliographyEntry;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Bibliografía adicional de los problemas asignados (US-20). */
@RestController
@Tag(name = "Bibliografía", description = "Enlaces de apoyo de los problemas asignados (US-20).")
public class BibliographyController {
    private final BibliographyService service;

    public BibliographyController(BibliographyService service) {
        this.service = service;
    }

    @Operation(summary = "Bibliografía de un problema asignado")
    @GetMapping("/problems/assigned/{competitionProblemId}/bibliography")
    public AssignmentBibliographyResponse forAssignment(@PathVariable Integer competitionProblemId) {
        return service.forAssignment(competitionProblemId);
    }

    @Operation(summary = "Bibliografía de los problemas de una competencia")
    @GetMapping("/competitions/{competitionId}/bibliography")
    public CompetitionBibliographyResponse forCompetition(@PathVariable Integer competitionId) {
        return service.forCompetition(competitionId);
    }

    @Operation(summary = "Agregar un enlace de bibliografía (coach responsable)")
    @PostMapping("/problems/assigned/{competitionProblemId}/bibliography")
    @ResponseStatus(HttpStatus.CREATED)
    public BibliographyEntry add(@PathVariable Integer competitionProblemId,
                                 @RequestBody BibliographyRequest request) {
        return service.add(competitionProblemId, request);
    }

    @Operation(summary = "Quitar un enlace de bibliografía (coach responsable)")
    @DeleteMapping("/problems/assigned/{competitionProblemId}/bibliography/{entryId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable Integer competitionProblemId, @PathVariable Integer entryId) {
        service.remove(competitionProblemId, entryId);
    }
}
