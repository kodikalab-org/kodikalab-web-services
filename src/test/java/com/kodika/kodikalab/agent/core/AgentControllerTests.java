package com.kodika.kodikalab.agent.core;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kodika.kodikalab.agent.app.dto.AgentResponse;
import com.kodika.kodikalab.agent.core.conversation.ChatRequest;
import com.kodika.kodikalab.common.exception.ServiceUnavailableException;
import com.kodika.kodikalab.common.exception.TooManyRequestsException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class AgentControllerTests {
    private final com.kodika.kodikalab.agent.app.actions.ActionService actions = mock(com.kodika.kodikalab.agent.app.actions.ActionService.class);
    private AgentController controller() { var c = new AgentController(service); c.useActions(actions); return c; }
    private final AgentService service = mock(AgentService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(controller())
            .setControllerAdvice(new AgentExceptionHandler()).build();

    @Test
    void returnsTheAgentResponseAndTrimsTheMessage() throws Exception {
        when(service.chat(any())).thenReturn(new AgentResponse("c-1", "insights", "Hola", null, null, null, null, null, null, null));

        send("{\"message\":\"  hola  \",\"teamId\":7}").andExpect(status().isOk())
                .andExpect(jsonPath("$.agent").value("insights"))
                .andExpect(jsonPath("$.problems").doesNotExist());

        verify(service).chat(new ChatRequest("hola", null, 7));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"message\":\"   \"}", "{\"message\":\"x\",\"teamId\":0}",
            "{\"message\":\"x\",\"conversationId\":\"not-a-uuid\"}", "not json"})
    void invalidBodiesAreRejectedBeforeTheAgent(String body) throws Exception {
        send(body).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.errors").exists());

        verifyNoInteractions(service);
    }

    @Test
    void aMessageLongerThanOneThousandCharactersIsRejected() throws Exception {
        send("{\"message\":\"" + "a".repeat(1001) + "\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.message").isNotEmpty());
    }

    @Test
    void limitsAndProviderFailuresKeepTheCommonErrorBody() throws Exception {
        when(service.chat(any())).thenThrow(new TooManyRequestsException("Espera"))
                .thenThrow(new ServiceUnavailableException("No disponible"));

        send("{\"message\":\"x\"}").andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message").value("Espera"));
        send("{\"message\":\"x\"}").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("No disponible"));
    }

    @Test
    void confirmationAndRejectionUseOnlyTheirDedicatedService() throws Exception {
        var response = new AgentResponse("6d778b44-a0fc-4eb8-bcd1-b6f13f743217", "actions", "Listo", null,null,null,null,null,null, null);
        when(actions.confirm(any())).thenReturn(response);
        when(actions.reject(any())).thenReturn(response);
        String body = "{\"conversationId\":\"6d778b44-a0fc-4eb8-bcd1-b6f13f743217\",\"actionId\":\"f996dc17-7cd2-4ad1-b5cd-0666e031030f\"}";
        mvc.perform(post("/agent/confirm").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
        mvc.perform(post("/agent/reject").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
        verify(actions).confirm(any()); verify(actions).reject(any()); verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"conversationId\":\"bad\",\"actionId\":\"bad\"}",
            "{\"conversationId\":\"6d778b44-a0fc-4eb8-bcd1-b6f13f743217\",\"actionId\":\"f996dc17-7cd2-4ad1-b5cd-0666e031030f\",\"draft\":false}"})
    void malformedDecisionsAndParameterSubstitutionAreRejected(String body) throws Exception {
        mvc.perform(post("/agent/confirm").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        verifyNoInteractions(actions,service);
    }

    @Test
    void aTimeoutIsA504AndAnUnknownConversationIsA404() throws Exception {
        when(service.chat(any())).thenThrow(new AgentTimeoutException(AgentDeadline.MESSAGE))
                .thenThrow(new com.kodika.kodikalab.common.exception.NotFoundException("La conversación no existe"));

        send("{\"message\":\"x\"}").andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.message").value(AgentDeadline.MESSAGE));
        send("{\"message\":\"x\"}").andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("La conversación no existe"));
    }

    private org.springframework.test.web.servlet.ResultActions send(String body) throws Exception {
        return mvc.perform(post("/agent/chat").contentType(MediaType.APPLICATION_JSON).content(body));
    }
}
