package com.kodika.kodikalab.knowledge;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

/**
 * Embeddings deterministas sin red: bolsa de palabras (sin tildes ni mayúsculas) repartida con un hash en
 * {@code outputSize} posiciones y normalizada. Textos con palabras en común quedan cerca; nunca llama a un proveedor.
 */
public class FakeEmbeddingModel implements EmbeddingModel {
    private final int outputSize;
    private final AtomicInteger calls = new AtomicInteger();
    private volatile boolean failing;

    public FakeEmbeddingModel(int outputSize) {
        this.outputSize = outputSize;
    }

    public void failing(boolean failing) {
        this.failing = failing;
    }

    public int calls() {
        return calls.get();
    }

    @Override
    public EmbeddingResponse call(EmbeddingRequest request) {
        calls.incrementAndGet();
        if (failing) {
            throw new IllegalStateException("embedding provider down");
        }
        List<Embedding> results = new ArrayList<>();
        int index = 0;
        for (String text : request.getInstructions()) {
            results.add(new Embedding(vector(text), index++));
        }
        return new EmbeddingResponse(results);
    }

    @Override
    public float[] embed(Document document) {
        return vector(document.getText());
    }

    @Override
    public int dimensions() {
        return outputSize;
    }

    float[] vector(String text) {
        float[] vector = new float[outputSize];
        String folded = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("[̀-ͯ]", "").toLowerCase(Locale.ROOT);
        for (String word : folded.split("[^a-z0-9]+")) {
            if (word.length() > 2) {
                vector[Math.floorMod(word.hashCode(), outputSize)] += 1f;
            }
        }
        double norm = 0;
        for (float value : vector) {
            norm += value * value;
        }
        norm = Math.sqrt(norm);
        if (norm == 0) {
            vector[0] = 1f;
            return vector;
        }
        for (int i = 0; i < vector.length; i++) {
            vector[i] = (float) (vector[i] / norm);
        }
        return vector;
    }
}
