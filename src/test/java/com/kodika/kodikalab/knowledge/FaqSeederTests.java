package com.kodika.kodikalab.knowledge;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.ObjectProvider;

class FaqSeederTests {
    private final FaqIndexer indexer = mock(FaqIndexer.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<EmbeddingModel> models = mock(ObjectProvider.class);

    private FaqSeeder seeder(boolean indexOnStartup) {
        var properties = new KnowledgeProperties(64, "fragmento_conocimiento", "public", true, 0.2, 1, 3000, 300,
                new KnowledgeProperties.Faq(indexOnStartup));
        return new FaqSeeder(indexer, models, properties);
    }

    @Test
    void doesNotIndexWhenStartupIndexingIsDisabledSoTestsNeverTouchTheSharedTable() {
        when(models.getIfAvailable()).thenReturn(mock(EmbeddingModel.class));

        seeder(false).run(null);

        verify(indexer, never()).sync();
    }

    @Test
    void indexesInTheBackgroundWhenEnabledAndEmbeddingsExist() {
        when(models.getIfAvailable()).thenReturn(mock(EmbeddingModel.class));

        seeder(true).run(null);

        verify(indexer, timeout(2000)).sync();
    }

    @Test
    void doesNothingWithoutAnEmbeddingProvider() {
        when(models.getIfAvailable()).thenReturn(null);

        seeder(true).run(null);

        verify(indexer, never()).sync();
    }
}
