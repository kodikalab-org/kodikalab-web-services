package com.kodika.kodikalab.knowledge;

import com.kodika.kodikalab.knowledge.dto.BibliographySearchResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Búsqueda en la biblioteca al preparar la bibliografía de un reto (US-20). Solo COACH (SecurityConfig). */
@RestController
@RequestMapping("/problems/bibliography")
@Tag(name = "Bibliografía")
public class BibliographySearchController {
    private final BibliographySearchService service;

    public BibliographySearchController(BibliographySearchService service) {
        this.service = service;
    }

    @Operation(summary = "Buscar bibliografía para un reto (coach)",
            description = "Coincidencias directas o, si no hay, sugerencias de temas relacionados con su explicación.")
    @GetMapping("/search")
    public BibliographySearchResponse search(@RequestParam(required = false) String q,
                                             @RequestParam(required = false) Integer problemId) {
        return service.search(q, problemId);
    }
}
