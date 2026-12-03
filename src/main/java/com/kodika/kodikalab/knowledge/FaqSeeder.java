package com.kodika.kodikalab.knowledge;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Indexa las preguntas frecuentes al arrancar, en segundo plano: calcular los embeddings llama a un proveedor externo y
 * no debe retrasar ni impedir el arranque. Sin proveedor de embeddings no hace nada.
 */
@Component
public class FaqSeeder implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(FaqSeeder.class);

    private final FaqIndexer indexer;
    private final ObjectProvider<EmbeddingModel> embeddingModels;
    private final KnowledgeProperties properties;

    public FaqSeeder(FaqIndexer indexer, ObjectProvider<EmbeddingModel> embeddingModels,
                     KnowledgeProperties properties) {
        this.properties = properties;
        this.indexer = indexer;
        this.embeddingModels = embeddingModels;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.faq().indexOnStartup()) {
            log.info("Indexación de las preguntas frecuentes al arrancar desactivada");
            return;
        }
        if (embeddingModels.getIfAvailable() == null) {
            log.info("Sin proveedor de embeddings: las preguntas frecuentes no se indexan en este arranque");
            return;
        }
        Thread seeding = new Thread(() -> {
            try {
                indexer.sync();
            } catch (RuntimeException e) {
                log.warn("No se pudieron indexar las preguntas frecuentes: {}", e.getClass().getSimpleName());
            }
        }, "faq-seeder");
        seeding.setDaemon(true);
        seeding.start();
    }
}
