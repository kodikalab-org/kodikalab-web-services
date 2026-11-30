package com.kodika.kodikalab.competitions.competitionaccess;

import com.kodika.kodikalab.assignments.AssignmentExceptionHandler;
import com.kodika.kodikalab.assignments.CompetitionStandingsController;
import com.kodika.kodikalab.assignments.CompetitionStandingsService;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.competitions.CompetitionExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CompetitionAccessControllerTests {
    CompetitionAccessService service;
    CompetitionStandingsService standings;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(CompetitionAccessService.class);
        standings = mock(CompetitionStandingsService.class);
        mvc = MockMvcBuilders.standaloneSetup(new CompetitionAccessController(service),
                        new CompetitionStandingsController(standings))
                .setControllerAdvice(new AssignmentExceptionHandler(), new CompetitionExceptionHandler(),
                        new ContestKeyExceptionHandler())
                .build();
    }

    @Test
    void theRightKeyAnswers200() throws Exception {
        when(service.grant(7, new AccessKeyRequest("clave"))).thenReturn(new CompetitionAccessResponse(7, true));

        mvc.perform(post("/competitions/7/access").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accessKey\":\"clave\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.competitionId").value(7))
                .andExpect(jsonPath("$.hasAccess").value(true));
    }

    @Test
    void aWrongKeyAnswers403WithAStableCodeAndASpanishMessage() throws Exception {
        when(service.grant(7, new AccessKeyRequest("mala"))).thenThrow(new ContestKeyInvalidException());

        mvc.perform(post("/competitions/7/access").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accessKey\":\"mala\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CONTEST_KEY_INVALID"))
                .andExpect(jsonPath("$.message").value("La clave de acceso es incorrecta"));
    }

    @Test
    void otherForbiddenErrorsKeepTheirMessageWithoutACode() throws Exception {
        when(service.grant(7, new AccessKeyRequest("x"))).thenThrow(new ForbiddenException("No pertenece a este equipo"));

        mvc.perform(post("/competitions/7/access").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accessKey\":\"x\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("No pertenece a este equipo"))
                .andExpect(jsonPath("$.code").doesNotExist());
    }

    @Test
    void theKeyRequiredErrorIsShapedForOtherControllersToo() throws Exception {
        when(standings.standings(5)).thenThrow(new ContestKeyRequiredException());

        mvc.perform(get("/competitions/5/standings"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CONTEST_KEY_REQUIRED"))
                .andExpect(jsonPath("$.message").exists());
    }
}
