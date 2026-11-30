package com.kodika.kodikalab.agent.history;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.kodika.kodikalab.agent.app.dto.AgentResponse;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** Cuerpos de {@code /agent/conversations}. Contrato: {@code docs/agent/contract.md}. */
public final class ConversationDtos {
    private ConversationDtos() {
    }

    public record Summary(UUID id, String title, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }

    public record Page(List<Summary> content, int page, int size, long totalElements, int totalPages) {
    }

    /** {@code response} is the full structured answer of an assistant message, so the UI can draw it again. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MessageView(Long id, MessageRole role, String content, AgentResponse response,
                              OffsetDateTime createdAt) {
    }

    public record Detail(UUID id, String title, OffsetDateTime createdAt, OffsetDateTime updatedAt,
                         List<MessageView> messages) {
    }

    public record RenameRequest(
            @NotBlank(message = "El título es obligatorio")
            @Size(max = ConversationHistoryService.MAX_TITLE,
                    message = "El título debe tener como máximo 120 caracteres") String title) {
        public RenameRequest {
            title = title == null ? null : title.strip();
        }
    }
}
