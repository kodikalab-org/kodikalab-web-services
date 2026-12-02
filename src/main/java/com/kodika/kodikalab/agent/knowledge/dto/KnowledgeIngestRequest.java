package com.kodika.kodikalab.agent.knowledge.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record KnowledgeIngestRequest(
        @NotBlank @Size(max = 200) String title,
        @NotBlank @Size(max = 400) String source,
        @NotBlank @Size(max = 120000) String text
) {
}
