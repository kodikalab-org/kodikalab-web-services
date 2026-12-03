package com.kodika.kodikalab.agent.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.kodika.kodikalab.agent.knowledge.dto.KnowledgeIngestRequest;
import com.kodika.kodikalab.common.exception.BadRequestException;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.ObjectProvider;

class KnowledgeServiceImplTests {

    private final KnowledgeChunkRepository repository = mock(KnowledgeChunkRepository.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<EmbeddingModel> embeddings = mock(ObjectProvider.class);
    private KnowledgeServiceImpl service;

    @BeforeEach
    void setUp() {
        when(embeddings.getIfAvailable()).thenReturn(null);
        when(repository.save(any())).thenAnswer(inv -> {
            KnowledgeChunk c = inv.getArgument(0);
            c.setId(1);
            return c;
        });
        when(repository.lexicalSearch(any(), anyInt())).thenAnswer(inv -> {
            KnowledgeChunk c = new KnowledgeChunk();
            c.setId(1);
            c.setTitle("US17");
            c.setSource("doc.txt");
            c.setContent("US-17 resume el desempeño del equipo antes de una competencia.");
            c.setChunkIndex(0);
            return List.of(c);
        });
        when(repository.vectorSearch(anyString(), anyInt())).thenReturn(List.of());
        service = new KnowledgeServiceImpl(repository, embeddings);
    }

    @Test
    void ingestTextRejectsBlank() {
        assertThatThrownBy(() -> service.ingestText(new KnowledgeIngestRequest("t", "s", "  ")))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void searchReturnsResults() {
        var response = service.search("US-17 desempeño", 5);
        assertThat(response.query()).contains("US-17");
        assertThat(response.results()).isNotEmpty();
        assertThat(response.results().getFirst().snippet()).contains("US-17");
    }

    @Test
    void searchRejectsShortQuery() {
        assertThatThrownBy(() -> service.search("a", 5)).isInstanceOf(BadRequestException.class);
    }
}
