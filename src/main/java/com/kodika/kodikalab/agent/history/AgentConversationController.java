package com.kodika.kodikalab.agent.history;

import com.kodika.kodikalab.profiles.CurrentUserResolver;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/agent/conversations")
@Tag(name = "Asistente de IA", description = "Historial de conversaciones del asistente, por persona.")
public class AgentConversationController {
    private final ConversationHistoryService history;
    private final CurrentUserResolver currentUser;

    public AgentConversationController(ConversationHistoryService history, CurrentUserResolver currentUser) {
        this.history = history;
        this.currentUser = currentUser;
    }

    @Operation(summary = "Listar mis conversaciones, la más reciente primero")
    @GetMapping
    public ConversationDtos.Page list(@RequestParam(defaultValue = "0") int page,
                                      @RequestParam(defaultValue = "20") int size) {
        return history.list(currentUser.currentUser(), page, size);
    }

    @Operation(summary = "Ver los mensajes de una conversación", description = "404 si no es de la persona.")
    @GetMapping("/{id}")
    public ConversationDtos.Detail detail(@PathVariable String id) {
        return history.detail(currentUser.currentUser(), ConversationHistoryService.parse(id));
    }

    @Operation(summary = "Cambiar el título de una conversación")
    @PatchMapping("/{id}")
    public ConversationDtos.Summary rename(@PathVariable String id,
                                           @Valid @RequestBody ConversationDtos.RenameRequest request) {
        return history.rename(currentUser.currentUser(), ConversationHistoryService.parse(id), request.title());
    }

    @Operation(summary = "Eliminar una conversación y sus mensajes")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String id) {
        history.delete(currentUser.currentUser(), ConversationHistoryService.parse(id));
    }
}
