package com.kodika.kodikalab.agent.knowledge.dto;

import java.util.List;

public record KnowledgeSearchResponse(String query, List<KnowledgeChunkResponse> results) {
}
