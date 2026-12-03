package com.kodika.kodikalab.agent.app.actions;

import com.kodika.kodikalab.agent.app.dto.ChoicesInfo;
import com.kodika.kodikalab.common.exception.BadRequestException;
import java.util.Map;

/** La preparación no puede continuar hasta que la persona elija una de las opciones. */
public class SelectionRequiredException extends BadRequestException {
    private final transient ChoicesInfo choices;
    /** Data that each option adds to the draft, keyed by the exact message of the option. */
    private final transient Map<String, Map<String, Object>> changes;

    SelectionRequiredException(String message, ChoicesInfo choices, Map<String, Map<String, Object>> changes) {
        super(message);
        this.choices = choices;
        this.changes = Map.copyOf(changes);
    }

    public ChoicesInfo choices() { return choices; }

    Map<String, Map<String, Object>> changes() { return changes; }
}
