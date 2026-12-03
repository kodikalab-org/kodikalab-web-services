package com.kodika.kodikalab.agent.app.tools;

import com.kodika.kodikalab.agent.app.actions.ActionService;
import com.kodika.kodikalab.agent.app.actions.SelectionRequiredException;
import com.kodika.kodikalab.agent.app.context.PendingActionStore;
import com.kodika.kodikalab.agent.app.context.PendingActionStore.Type;
import com.kodika.kodikalab.agent.app.dto.ResponseData;
import com.kodika.kodikalab.common.exception.*;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

@Component
public class ActionsTools {
    public enum CreationMode { BORRADOR, PUBLICADO }
    public enum ResultMode { PENDIENTE, CONFIRMADO }
    private final ActionService service;
    public ActionsTools(ActionService service) { this.service = service; }

    @Tool(description = "Prepares joining a group; NEVER joins. Call even for incomplete instructions. Use only a group name the user identified, never invent a recommended group. Omitted fields retain the current draft. One preparation per message.")
    public ToolOutcome prepareJoinGroup(
            @ToolParam(required = false, description = "Exact group name stated by the user; ? if unclear.") String groupName,
            @ToolParam(required = false, description = "True only for an explicitly NEW action, not a continuation or retry.") Boolean newAction,
            ToolContext context) {
        return prepare(Type.JOIN_GROUP, fields("groupName", groupName, "newAction", newAction), context);
    }

    @Tool(description = "Prepares creating a group; NEVER writes. Call for incomplete instructions too. Omit unknown fields; Java requests missing data. Do not invent a publishing mode. Omitted fields retain the draft. One preparation per message.")
    public ToolOutcome prepareCreateGroup(
            @ToolParam(required = false) String name,
            @ToolParam(required = false) String description,
            @ToolParam(required = false) String expectedLevel,
            @ToolParam(required = false) Integer maxCapacity,
            @ToolParam(required = false) String sessionSchedule,
            @ToolParam(required = false, description = "PUBLICO or PROTEGIDO, only if specified.") String visibility,
            @ToolParam(required = false, description = "BORRADOR when the user asks for a draft; PUBLICADO when asking to create and publish. Omit ONLY when unspecified.") CreationMode creationMode,
            @ToolParam(required = false, description = "True only for an explicitly NEW action, not a continuation or retry.") Boolean newAction,
            ToolContext context) {
        return prepare(Type.CREATE_GROUP, fields("name", name, "description", description, "expectedLevel", expectedLevel,
                "maxCapacity", maxCapacity, "sessionSchedule", sessionSchedule, "visibility", visibility, "draft", creationMode == null ? null : creationMode == CreationMode.BORRADOR, "newAction", newAction), context);
    }

    @Tool(description = "Prepares a NEW official competition result; NEVER writes or updates an existing result. Omit unknown fields, retain draft fields, and call even when incomplete. The human must use the application's button. One preparation per message.")
    public ToolOutcome prepareOfficialResult(
            @ToolParam(required = false) String teamName,
            @ToolParam(required = false) String competitionName,
            @ToolParam(required = false) Integer finalPosition,
            @ToolParam(required = false) Integer solvedProblems,
            @ToolParam(required = false, description = "PENDIENTE to save a partial result, CONFIRMADO to publish it officially. Omit when unspecified. Neither executes the action.") ResultMode resultMode,
            @ToolParam(required = false, description = "True only for an explicitly NEW action, not a continuation or retry.") Boolean newAction,
            ToolContext context) {
        return prepare(Type.OFFICIAL_RESULT, fields("teamName", teamName, "competitionName", competitionName,
                "finalPosition", finalPosition, "solvedProblems", solvedProblems, "confirm", resultMode == null ? null : resultMode == ResultMode.CONFIRMADO, "newAction", newAction), context);
    }

    /**
     * Applies the option the person picked, when the message is exactly one offered for the current draft, so the
     * choice never depends on the model reading it again. Empty when the message is anything else.
     */
    public Optional<ToolOutcome> select(String conversationId, String message, ResponseData data) {
        return service.selection(conversationId, message).map(selection -> prepare(selection.type(),
                selection.changes(), new ToolContext(Map.of(ResponseData.CONTEXT_KEY, data,
                        PendingActionStore.CONVERSATION_KEY, conversationId))));
    }

    private ToolOutcome prepare(Type type, Map<String, Object> fields, ToolContext context) {
        ResponseData data = ResponseData.from(context);
        if (!data.beginActionPreparation()) return ToolOutcome.of(ToolOutcome.Status.INSUFFICIENT_DATA, "Solo puedo hacer una preparación por mensaje. No se hizo ningún cambio.");
        Object conversation = context.getContext().get(PendingActionStore.CONVERSATION_KEY);
        if (!(conversation instanceof String conversationId)) throw new IllegalStateException("Falta el contexto de acciones");
        try {
            var entry = service.prepare(conversationId, type, fields);
            data.setAction(ActionService.info(entry));
            // This text reaches the person as it is: the actions agent has no second model turn.
            return ToolOutcome.of(ToolOutcome.Status.OK, "Revisa la propuesta y pulsa Confirmar o Cancelar.");
        } catch (SelectionRequiredException exception) {
            data.setChoices(exception.choices());
            return ToolOutcome.of(ToolOutcome.Status.INSUFFICIENT_DATA, exception.getMessage());
        } catch (ForbiddenException exception) {
            return ToolOutcome.of(ToolOutcome.Status.DENIED, exception.getMessage());
        } catch (BadRequestException | NotFoundException | ConflictException exception) {
            return ToolOutcome.of(ToolOutcome.Status.INSUFFICIENT_DATA, exception.getMessage());
        } catch (FieldValidationException exception) {
            return new ToolOutcome(ToolOutcome.Status.INSUFFICIENT_DATA, exception.getMessage(), List.copyOf(exception.getErrors().values()));
        }
    }

    private static Map<String, Object> fields(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            Object value = pairs[i + 1];
            if (value != null) result.put((String) pairs[i], value instanceof String text ? text.strip() : value);
        }
        return result;
    }
}
