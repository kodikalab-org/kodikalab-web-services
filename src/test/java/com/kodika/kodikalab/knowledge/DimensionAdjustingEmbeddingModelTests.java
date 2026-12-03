package com.kodika.kodikalab.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingRequest;

class DimensionAdjustingEmbeddingModelTests {

    private static double norm(float[] vector) {
        double sum = 0;
        for (float value : vector) {
            sum += value * value;
        }
        return Math.sqrt(sum);
    }

    @Test
    void aLongerVectorIsTruncatedToTheFirstValuesAndRenormalized() {
        var model = new DimensionAdjustingEmbeddingModel(() -> new FakeEmbeddingModel(1536), 512);

        float[] vector = model.embed("programacion dinamica");

        assertThat(vector).hasSize(512);
        assertThat(norm(vector)).isCloseTo(1.0, within(1e-5));
        assertThat(model.dimensions()).isEqualTo(512);
    }

    @Test
    void truncationKeepsTheDirectionOfTheFirstValues() {
        float[] original = {3f, 4f, 12f, 99f};
        var model = new DimensionAdjustingEmbeddingModel(() -> null, 2);

        float[] cut = model.adjust(original);

        assertThat(cut).containsExactly(0.6f, 0.8f);
    }

    @Test
    void aVectorOfTheRightSizeIsLeftUntouched() {
        var model = new DimensionAdjustingEmbeddingModel(() -> null, 3);
        float[] same = {1f, 2f, 3f};

        assertThat(model.adjust(same)).isSameAs(same);
    }

    @Test
    void aShorterVectorFailsClearlyInsteadOfBeingPadded() {
        var model = new DimensionAdjustingEmbeddingModel(() -> new FakeEmbeddingModel(256), 512);

        assertThatThrownBy(() -> model.embed("texto")).isInstanceOf(KnowledgeUnavailableException.class)
                .hasMessageContaining("256").hasMessageContaining("512");
    }

    @Test
    void batchCallsAreAdjustedToo() {
        var model = new DimensionAdjustingEmbeddingModel(() -> new FakeEmbeddingModel(1024), 512);

        var response = model.call(new EmbeddingRequest(List.of("uno", "dos"), null));

        assertThat(response.getResults()).hasSize(2).allSatisfy(result -> assertThat(result.getOutput()).hasSize(512));
    }

    @Test
    void withoutAModelOrWhenTheProviderFailsTheKnowledgeIsUnavailable() {
        var none = new DimensionAdjustingEmbeddingModel(() -> null, 512);
        assertThatThrownBy(() -> none.embed("texto")).isInstanceOf(KnowledgeUnavailableException.class);

        FakeEmbeddingModel failing = new FakeEmbeddingModel(512);
        failing.failing(true);
        var broken = new DimensionAdjustingEmbeddingModel(() -> failing, 512);
        assertThatThrownBy(() -> broken.call(new EmbeddingRequest(List.of("x"), null)))
                .isInstanceOf(KnowledgeUnavailableException.class);
    }
}
