package com.kodika.kodikalab.agent.knowledge;

import com.kodika.kodikalab.agent.knowledge.dto.KnowledgeChunkResponse;
import com.kodika.kodikalab.agent.knowledge.dto.KnowledgeIngestRequest;
import com.kodika.kodikalab.agent.knowledge.dto.KnowledgeSearchResponse;
import java.util.List;
import org.springframework.web.multipart.MultipartFile;

public interface KnowledgeService {
    KnowledgeSearchResponse search(String query, int limit);

    List<KnowledgeChunkResponse> ingestText(KnowledgeIngestRequest request);

    List<KnowledgeChunkResponse> ingestPdf(MultipartFile file, String title);
}
