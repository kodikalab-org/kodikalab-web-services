package com.kodika.kodikalab.knowledge;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

/**
 * Garantiza que cada vector tenga exactamente {@code dimensions} valores. Un proveedor compatible con OpenAI puede
 * ignorar el parámetro {@code dimensions}; si devuelve vectores más largos se recortan a los primeros N valores y se
 * renormalizan (válido para modelos Matryoshka como embed-v4.0). Un vector más corto no se puede completar sin
 * falsearlo: se rechaza. Sin modelo configurado, {@link KnowledgeUnavailableException}.
 */
public class DimensionAdjustingEmbeddingModel implements EmbeddingModel {
    private final Supplier<EmbeddingModel> delegate;
    private final int dimensions;

    public DimensionAdjustingEmbeddingModel(Supplier<EmbeddingModel> delegate, int dimensions) {
        this.delegate = delegate;
        this.dimensions = dimensions;
    }

    @Override
    public EmbeddingResponse call(EmbeddingRequest request) {
        EmbeddingResponse response;
        try {
            response = model().call(request);
        } catch (KnowledgeUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new KnowledgeUnavailableException("El proveedor de embeddings no respondió", e);
        }
        List<Embedding> adjusted = new ArrayList<>();
        for (Embedding embedding : response.getResults()) {
            adjusted.add(new Embedding(adjust(embedding.getOutput()), embedding.getIndex(), embedding.getMetadata()));
        }
        return new EmbeddingResponse(adjusted, response.getMetadata());
    }

    @Override
    public float[] embed(Document document) {
        try {
            return adjust(model().embed(document));
        } catch (KnowledgeUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new KnowledgeUnavailableException("El proveedor de embeddings no respondió", e);
        }
    }

    @Override
    public int dimensions() {
        return dimensions;
    }

    private EmbeddingModel model() {
        EmbeddingModel model = delegate.get();
        if (model == null) {
            throw new KnowledgeUnavailableException("No hay un proveedor de embeddings configurado");
        }
        return model;
    }

    /** Recorta y renormaliza (L2) si es más largo; rechaza si es más corto. */
    float[] adjust(float[] vector) {
        if (vector.length == dimensions) {
            return vector;
        }
        if (vector.length < dimensions) {
            throw new KnowledgeUnavailableException("El proveedor devolvió vectores de " + vector.length
                    + " dimensiones y se esperaban " + dimensions);
        }
        float[] cut = new float[dimensions];
        System.arraycopy(vector, 0, cut, 0, dimensions);
        double norm = 0;
        for (float value : cut) {
            norm += (double) value * value;
        }
        norm = Math.sqrt(norm);
        if (norm == 0) {
            throw new KnowledgeUnavailableException("El vector recortado no tiene magnitud");
        }
        for (int i = 0; i < cut.length; i++) {
            cut[i] = (float) (cut[i] / norm);
        }
        return cut;
    }
}
