package com.kodika.kodikalab.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
    void indexesInTheBackgroundWhenEnabledAndEmbeddingsExist() throws InterruptedException {
        when(models.getIfAvailable()).thenReturn(mock(EmbeddingModel.class));

        // Not verify(timeout(..)): sync() is synchronized, so polling it holds the mock's monitor and the seeding
        // thread could never enter if the verification started first.
        var synced = new CountDownLatch(1);
        doAnswer(invocation -> {
            synced.countDown();
            return null;
        }).when(indexer).sync();

        seeder(true).run(null);

        assertThat(synced.await(10, TimeUnit.SECONDS)).isTrue();
        verify(indexer).sync();
    }

    @Test
    void doesNothingWithoutAnEmbeddingProvider() {
        when(models.getIfAvailable()).thenReturn(null);

        seeder(true).run(null);

        verify(indexer, never()).sync();
    }
}
