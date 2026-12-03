package com.kodika.kodikalab.analytics;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kodika.kodikalab.analytics.dto.TeamPerformanceSummary;
import com.kodika.kodikalab.analytics.dto.TeamPerformanceSummary.Metrics;
import com.kodika.kodikalab.analytics.dto.TeamPerformanceSummary.TopicInsight;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.common.exception.NotFoundException;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class TeamSummaryControllerTests {
    TeamPerformanceSummaryService service = mock(TeamPerformanceSummaryService.class);
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new TeamSummaryController(service))
                .setControllerAdvice(new TeamSummaryExceptionHandler()).build();
    }

    @Test
    void returnsTheContractShape() throws Exception {
        when(service.getSummary(1)).thenReturn(new TeamPerformanceSummary(1, "Algoritmos",
                OffsetDateTime.parse("2026-12-03T12:00:00Z"),
                new TeamPerformanceSummary.Period(OffsetDateTime.parse("2026-11-01T10:00:00Z"),
                        OffsetDateTime.parse("2026-11-02T12:00:00Z")),
                TeamPerformanceSummary.Status.OK,
                new Metrics(2, 6, 4, new BigDecimal("66.67"), 2,
                        new TeamPerformanceSummary.LastContest("Concurso 2",
                                OffsetDateTime.parse("2026-11-02T12:00:00Z"), 3)),
                List.of(new TopicInsight("Grafos", "cobertura 100%")), List.of(), List.of("c"), List.of("n"),
                List.of("u")));

        mvc.perform(get("/analytics/teams/1/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.teamId").value(1))
                .andExpect(jsonPath("$.teamName").value("Algoritmos"))
                .andExpect(jsonPath("$.status").value("OK"))
                .andExpect(jsonPath("$.period.from").exists())
                .andExpect(jsonPath("$.metrics.activeMembers").value(2))
                .andExpect(jsonPath("$.metrics.completionRate").value(66.67))
                .andExpect(jsonPath("$.metrics.lastContest.bestPosition").value(3))
                .andExpect(jsonPath("$.strengths[0].topic").value("Grafos"))
                .andExpect(jsonPath("$.strengths[0].evidence").value("cobertura 100%"))
                .andExpect(jsonPath("$.toReinforce.length()").value(0))
                .andExpect(jsonPath("$.confirmed[0]").value("c"))
                .andExpect(jsonPath("$.needsEvidence[0]").value("n"))
                .andExpect(jsonPath("$.unavailable[0]").value("u"));
    }

    @Test
    void mapsForbiddenAndNotFound() throws Exception {
        when(service.getSummary(2)).thenThrow(new ForbiddenException("No tiene autorización"));
        when(service.getSummary(3)).thenThrow(new NotFoundException("El equipo no existe"));

        mvc.perform(get("/analytics/teams/2/summary")).andExpect(status().isForbidden());
        mvc.perform(get("/analytics/teams/3/summary")).andExpect(status().isNotFound());
    }

    @Test
    void malformedIdIs400WithoutCallingTheService() throws Exception {
        mvc.perform(get("/analytics/teams/abc/summary")).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
}
