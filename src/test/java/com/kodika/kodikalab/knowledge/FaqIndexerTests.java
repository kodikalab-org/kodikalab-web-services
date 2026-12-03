package com.kodika.kodikalab.knowledge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class FaqIndexerTests {
    private final InMemoryKnowledgeRepository repository = new InMemoryKnowledgeRepository();
    private final List<FaqCatalog.FaqFile> files = new ArrayList<>();
    private final FaqCatalog catalog = new FaqCatalog() {
        @Override
        public List<FaqFile> files() {
            return files;
        }
    };
    private final FaqIndexer indexer = new FaqIndexer(repository, catalog);

    private static FaqCatalog.FaqFile file(String name, String answer) {
        return FaqCatalog.parse(name, "# T\n## Pregunta uno\n" + answer + "\n## Pregunta dos\nOtra respuesta\n");
    }

    @Test
    void anEntryPerQuestionIsIndexedWithTheirFileAsSource() {
        files.add(file("faq/grupos.md", "Primera respuesta"));

        FaqIndexer.Result result = indexer.sync();

        assertThat(result).isEqualTo(new FaqIndexer.Result(1, 0, 0, 0, true));
        assertThat(repository.chunks).hasSize(2).allSatisfy(chunk -> assertThat(chunk.getMetadata())
                .containsEntry("type", "FAQ").containsEntry("source", "faq/grupos.md").containsKey("contentHash"));
        assertThat(repository.chunks).extracting(chunk -> chunk.getMetadata().get("title"))
                .containsExactly("Pregunta uno", "Pregunta dos");
    }

    @Test
    void anUnchangedFileIsSkippedAndNothingIsWrittenAgain() {
        files.add(file("faq/grupos.md", "Primera respuesta"));
        indexer.sync();
        repository.operations.clear();

        FaqIndexer.Result result = indexer.sync();

        assertThat(result).isEqualTo(new FaqIndexer.Result(0, 0, 1, 0, true));
        assertThat(repository.operations).isEmpty();
        assertThat(repository.chunks).hasSize(2);
    }

    @Test
    void aChangedFileReplacesItsChunksAddingTheNewOnesBeforeDroppingTheOldOnes() {
        files.add(file("faq/grupos.md", "Primera respuesta"));
        indexer.sync();
        repository.operations.clear();
        files.set(0, file("faq/grupos.md", "Respuesta corregida"));

        FaqIndexer.Result result = indexer.sync();

        assertThat(result).isEqualTo(new FaqIndexer.Result(0, 1, 0, 0, true));
        assertThat(repository.operations.get(0)).isEqualTo("add:2");
        assertThat(repository.operations.get(1)).startsWith("replace:");
        assertThat(repository.chunks).hasSize(2);
        assertThat(repository.chunks.get(0).getText()).contains("Respuesta corregida");
    }

    @Test
    void aRemovedFileLosesItsChunks() {
        files.add(file("faq/grupos.md", "Primera respuesta"));
        files.add(file("faq/perfil.md", "Perfil"));
        indexer.sync();

        files.remove(1);
        FaqIndexer.Result result = indexer.sync();

        assertThat(result).isEqualTo(new FaqIndexer.Result(0, 0, 1, 1, true));
        assertThat(repository.chunks).hasSize(2).allSatisfy(chunk ->
                assertThat(chunk.getMetadata()).containsEntry("source", "faq/grupos.md"));
    }

    @Test
    void withoutEmbeddingsNothingIsStoredAndItStaysPendingWithoutFailing() {
        files.add(file("faq/grupos.md", "Primera respuesta"));
        repository.embeddingsDown = true;

        FaqIndexer.Result result = indexer.sync();

        assertThat(result.complete()).isFalse();
        assertThat(repository.chunks).isEmpty();

        repository.embeddingsDown = false;
        assertThat(indexer.sync()).isEqualTo(new FaqIndexer.Result(1, 0, 0, 0, true));
    }
}
