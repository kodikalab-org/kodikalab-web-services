package com.kodika.kodikalab.analytics;

import com.kodika.kodikalab.analytics.dto.TeamPerformanceSummary;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/analytics")
@Tag(name = "Analítica", description = "Ranking, progreso y reportes por equipo (US-10, US-11, US-12, US-14, US-17).")
public class TeamSummaryController {
    private final TeamPerformanceSummaryService service;

    public TeamSummaryController(TeamPerformanceSummaryService service) {
        this.service = service;
    }

    @GetMapping("/teams/{teamId}/summary")
    public ResponseEntity<TeamPerformanceSummary> getSummary(@PathVariable Integer teamId) {
        return ResponseEntity.ok(service.getSummary(teamId));
    }
}
