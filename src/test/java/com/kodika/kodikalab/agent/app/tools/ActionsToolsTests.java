package com.kodika.kodikalab.agent.app.tools;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.kodika.kodikalab.agent.app.actions.ActionService;
import com.kodika.kodikalab.agent.app.context.PendingActionStore;
import com.kodika.kodikalab.agent.app.context.PendingActionStore.Type;
import com.kodika.kodikalab.agent.app.dto.ResponseData;
import com.kodika.kodikalab.common.exception.BadRequestException;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.support.ToolCallbacks;

class ActionsToolsTests {
    @Test void onlyTheThreePreparationToolsAreExposedWithoutIdentityOrExecutableArguments() {
        var callbacks = ToolCallbacks.from(new ActionsTools(mock(ActionService.class)));
        assertThat(callbacks).extracting(c -> c.getToolDefinition().name()).containsExactlyInAnyOrder("prepareJoinGroup","prepareCreateGroup","prepareOfficialResult");
        for (var callback : callbacks) assertThat(callback.getToolDefinition().inputSchema())
                .doesNotContain("userId","conversationId","actionId","invitationCode","sql","endpoint");
    }

    @Test void incompleteArgumentsArePreparedOnceAndCannotConfirmAnything() {
        var service = mock(ActionService.class);
        when(service.prepare(any(),any(),any())).thenThrow(new BadRequestException("Indica nombre y modo"));
        var callback = Arrays.stream(ToolCallbacks.from(new ActionsTools(service)))
                .filter(c -> c.getToolDefinition().name().equals("prepareCreateGroup")).findFirst().orElseThrow();
        var data = new ResponseData();
        var context = new ToolContext(Map.of(ResponseData.CONTEXT_KEY,data,PendingActionStore.CONVERSATION_KEY,"c"));
        assertThat(callback.call("{}",context)).contains("INSUFFICIENT_DATA","Indica");
        assertThat(callback.call("{\"name\":\"A\"}",context)).contains("una preparación");
        verify(service,times(1)).prepare("c",Type.CREATE_GROUP,Map.of());
        verify(service,never()).confirm(any());
        assertThat(data.toResponse("c","actions","x").action()).isNull();
    }
    @Test void explicitModesMapToTheExistingFalseBooleansWithoutInventingDefaults() {
        var service = mock(ActionService.class);
        when(service.prepare(any(),any(),any())).thenThrow(new BadRequestException("validación"));
        var callbacks=ToolCallbacks.from(new ActionsTools(service));
        var context=new ToolContext(Map.of(ResponseData.CONTEXT_KEY,new ResponseData(),PendingActionStore.CONVERSATION_KEY,"c"));
        Arrays.stream(callbacks).filter(c->c.getToolDefinition().name().equals("prepareCreateGroup")).findFirst().orElseThrow()
            .call("{\"name\":\"A\",\"creationMode\":\"PUBLICADO\"}",context);
        verify(service).prepare("c",Type.CREATE_GROUP,Map.of("name","A","draft",false));
        var next=new ToolContext(Map.of(ResponseData.CONTEXT_KEY,new ResponseData(),PendingActionStore.CONVERSATION_KEY,"c"));
        Arrays.stream(callbacks).filter(c->c.getToolDefinition().name().equals("prepareOfficialResult")).findFirst().orElseThrow()
            .call("{\"resultMode\":\"PENDIENTE\"}",next);
        verify(service).prepare("c",Type.OFFICIAL_RESULT,Map.of("confirm",false));
    }

}
