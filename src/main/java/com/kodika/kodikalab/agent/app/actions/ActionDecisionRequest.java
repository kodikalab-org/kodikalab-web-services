package com.kodika.kodikalab.agent.app.actions;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.kodika.kodikalab.common.exception.BadRequestException;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public record ActionDecisionRequest(String conversationId, String actionId) {
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static ActionDecisionRequest read(JsonNode body) {
        if (body == null || !body.isObject() || body.size() != 2
                || !body.has("conversationId") || !body.has("actionId")) {
            throw new BadRequestException("Envía únicamente conversationId y actionId");
        }
        return new ActionDecisionRequest(uuid(body.get("conversationId")), uuid(body.get("actionId")));
    }

    private static String uuid(JsonNode node) {
        if (!node.isString() || !node.stringValue().matches("[0-9a-fA-F]{8}-([0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}")) {
            throw new BadRequestException("Los identificadores de acción y conversación deben ser UUID válidos");
        }
        return UUID.fromString(node.stringValue()).toString();
    }
}
