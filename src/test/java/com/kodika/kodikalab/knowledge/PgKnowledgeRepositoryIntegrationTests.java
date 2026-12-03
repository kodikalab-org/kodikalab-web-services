package com.kodika.kodikalab.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** Almacén real (pgvector) con embeddings falsos. Opt-in: requiere {@code KNOWLEDGE_TEST_DB_URL}. */
@EnabledIfEnvironmentVariable(named = KnowledgeTestDatabase.ENV, matches = ".+")
class PgKnowledgeRepositoryIntegrationTests {
    private static final KnowledgeProperties PROPERTIES = new KnowledgeProperties(512, "fragmento_conocimiento",
            "public", true, 0.2, 1, 3000, 300, new KnowledgeProperties.Faq(true));

    private static PgKnowledgeRepository repository(KnowledgeTestDatabase db, FakeEmbeddingModel model) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        if (model != null) {
            beans.addBean("model", model);
        }
        return new PgKnowledgeRepository(new LazyKnowledgeVectorStore(db.jdbc, PROPERTIES,
                beans.getBeanProvider(EmbeddingModel.class)), db.jdbc, PROPERTIES);
    }

    private static Document chunk(String documentId, KnowledgeType type, String title, String text, int index,
                                  List<String> topics, DifficultyLevel level, String hash) {
        Map<String, Object> meta = new java.util.LinkedHashMap<>();
        meta.put(KnowledgeMetadata.TYPE, type.name());
        meta.put(KnowledgeMetadata.DOCUMENT_ID, documentId);
        meta.put(KnowledgeMetadata.TITLE, title);
        meta.put(KnowledgeMetadata.SOURCE, title + ".pdf");
        meta.put(KnowledgeMetadata.TOPICS, topics);
        meta.put(KnowledgeMetadata.TOPIC_LABELS, topics);
        if (level != null) {
            meta.put(KnowledgeMetadata.DIFFICULTY, level.name());
        }
        meta.put(KnowledgeMetadata.CHUNK_INDEX, index);
        meta.put(KnowledgeMetadata.PAGE, index + 1);
        meta.put(KnowledgeMetadata.CONTENT_HASH, hash);
        meta.put(KnowledgeMetadata.UPLOADED_BY, 7);
        meta.put(KnowledgeMetadata.UPLOADED_BY_NAME, "Coach Prueba");
        meta.put(KnowledgeMetadata.CREATED_AT, OffsetDateTime.now().toString());
        return Document.builder().id(UUID.randomUUID().toString()).text(text).metadata(meta).build();
    }

    @Test
    void storesSearchesFiltersListsAndDeletes() throws Exception {
        try (KnowledgeTestDatabase db = new KnowledgeTestDatabase()) {
            PgKnowledgeRepository repo = repository(db, new FakeEmbeddingModel(512));
            String dp = UUID.randomUUID().toString();
            String graphs = UUID.randomUUID().toString();
            String faq = UUID.randomUUID().toString();
            repo.add(List.of(
                    chunk(dp, KnowledgeType.RECURSO, "Libro de DP", "programacion dinamica memoizacion subproblemas", 0,
                            List.of("dp"), DifficultyLevel.INTERMEDIO, "h1"),
                    chunk(dp, KnowledgeType.RECURSO, "Libro de DP", "mochila dinamica tabulacion estados", 1,
                            List.of("dp"), DifficultyLevel.INTERMEDIO, "h1"),
                    chunk(graphs, KnowledgeType.RECURSO, "Grafos", "recorridos bfs dfs grafos componentes", 0,
                            List.of("graphs"), DifficultyLevel.PRINCIPIANTE, "h2"),
                    chunk(faq, KnowledgeType.FAQ, "Como me uno a un grupo", "pulsa unirme con el codigo del grupo", 0,
                            List.of(), null, "h3")));

            List<KnowledgeHit> semantic = repo.vectorSearch("programacion dinamica", KnowledgeFilter.of(KnowledgeType.RECURSO), 5, 0.1);
            assertThat(semantic).isNotEmpty();
            assertThat(semantic.get(0).documentId()).isEqualTo(dp);
            assertThat(semantic.get(0).topicKeys()).containsExactly("dp");
            assertThat(semantic).noneMatch(hit -> hit.type() == KnowledgeType.FAQ);

            List<KnowledgeHit> byTopic = repo.vectorSearch("recorridos", new KnowledgeFilter(List.of(KnowledgeType.RECURSO),
                    List.of("graphs"), List.of()), 5, 0.0);
            assertThat(byTopic).extracting(KnowledgeHit::documentId).containsOnly(graphs);
            List<KnowledgeHit> byLevel = repo.vectorSearch("recorridos grafos", new KnowledgeFilter(
                    List.of(KnowledgeType.RECURSO), List.of(), List.of(DifficultyLevel.PRINCIPIANTE)), 5, 0.0);
            assertThat(byLevel).extracting(KnowledgeHit::documentId).containsOnly(graphs);
            assertThat(repo.vectorSearch("programacion dinamica", new KnowledgeFilter(List.of(KnowledgeType.RECURSO),
                    List.of("dp"), List.of(DifficultyLevel.AVANZADO)), 5, 0.0)).isEmpty();

            List<KnowledgeHit> text = repo.textSearch("memoizacion", KnowledgeFilter.of(KnowledgeType.RECURSO), 5);
            assertThat(text).extracting(KnowledgeHit::documentId).containsExactly(dp);
            assertThat(repo.textSearch("memoizacion", new KnowledgeFilter(List.of(KnowledgeType.RECURSO),
                    List.of("graphs"), List.of()), 5)).isEmpty();

            List<StoredDocument> documents = repo.listDocuments(KnowledgeType.RECURSO);
            assertThat(documents).extracting(StoredDocument::documentId).containsExactlyInAnyOrder(dp, graphs);
            StoredDocument stored = repo.findDocument(dp).orElseThrow();
            assertThat(stored.chunks()).isEqualTo(2);
            assertThat(stored.difficulty()).isEqualTo(DifficultyLevel.INTERMEDIO);
            assertThat(stored.uploadedBy()).isEqualTo(7);
            assertThat(stored.uploadedByName()).isEqualTo("Coach Prueba");
            assertThat(repo.findByHash(KnowledgeType.RECURSO, "h2")).get().extracting(StoredDocument::documentId).isEqualTo(graphs);
            assertThat(repo.findByHash(KnowledgeType.FAQ, "h2")).isEmpty();

            repo.deleteByDocumentExceptHash(dp, "h1");
            assertThat(repo.findDocument(dp)).isPresent();
            repo.deleteByDocumentExceptHash(dp, "otro");
            assertThat(repo.findDocument(dp)).isEmpty();
            repo.deleteByDocument(graphs);
            assertThat(repo.listDocuments(KnowledgeType.RECURSO)).isEmpty();
            assertThat(repo.listDocuments(KnowledgeType.FAQ)).hasSize(1);
        }
    }

    @Test
    void withoutEmbeddingsTheStoreIsUnavailableButTextSearchAndDeleteStillWork() throws Exception {
        try (KnowledgeTestDatabase db = new KnowledgeTestDatabase()) {
            FakeEmbeddingModel model = new FakeEmbeddingModel(512);
            String id = UUID.randomUUID().toString();
            repository(db, model).add(List.of(chunk(id, KnowledgeType.RECURSO, "Libro", "busqueda binaria sobre la respuesta",
                    0, List.of("binary search"), DifficultyLevel.INTERMEDIO, "h")));

            PgKnowledgeRepository withoutModel = repository(db, null);
            assertThatThrownBy(() -> withoutModel.vectorSearch("busqueda", KnowledgeFilter.of(KnowledgeType.RECURSO), 3, 0))
                    .isInstanceOf(KnowledgeUnavailableException.class);
            assertThatThrownBy(() -> withoutModel.add(List.of(chunk(UUID.randomUUID().toString(), KnowledgeType.RECURSO,
                    "X", "texto", 0, List.of(), DifficultyLevel.INTERMEDIO, "x")))).isInstanceOf(KnowledgeUnavailableException.class);
            assertThat(withoutModel.textSearch("busqueda", KnowledgeFilter.of(KnowledgeType.RECURSO), 3)).hasSize(1);

            model.failing(true);
            assertThatThrownBy(() -> repository(db, model).vectorSearch("busqueda", KnowledgeFilter.of(KnowledgeType.RECURSO), 3, 0))
                    .isInstanceOf(KnowledgeUnavailableException.class);
            withoutModel.deleteByDocument(id);
            assertThat(withoutModel.findDocument(id)).isEmpty();
        }
    }
}
