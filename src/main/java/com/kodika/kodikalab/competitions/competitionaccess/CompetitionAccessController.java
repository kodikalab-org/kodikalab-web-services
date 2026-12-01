package com.kodika.kodikalab.competitions.competitionaccess;

import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Validación de la clave de una competencia privada, bajo {@code /api/competitions/{competitionId}/access}. */
@RestController
@RequestMapping("/competitions")
@Tag(name = "Competencias", description = "Competencias y resultados oficiales (US-13).")
public class CompetitionAccessController {
    private final CompetitionAccessService accessService;

    public CompetitionAccessController(CompetitionAccessService accessService) {
        this.accessService = accessService;
    }

    @PostMapping("/{competitionId}/access")
    public CompetitionAccessResponse access(@PathVariable Integer competitionId,
                                            @RequestBody AccessKeyRequest request) {
        return accessService.grant(competitionId, request);
    }
}
