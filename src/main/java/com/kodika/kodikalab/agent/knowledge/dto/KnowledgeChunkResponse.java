package com.kodika.kodikalab.agent.knowledge.dto;

public record KnowledgeChunkResponse(
        Integer id,
        String source,
        String title,
        Integer page,
        String snippet,
        double score
) {
}
