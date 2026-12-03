package com.kodika.kodikalab.config;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Señal de vida para monitores externos. Es público y no consulta la base ni ningún proveedor: solo dice que la
 * aplicación está en marcha, así que pingearlo no cuesta nada.
 */
@RestController
@Tag(name = "Estado", description = "Disponibilidad de la API")
public class HealthController {

    @Operation(summary = "Comprobar que la API está en marcha")
    @SecurityRequirements
    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "UP");
    }
}
