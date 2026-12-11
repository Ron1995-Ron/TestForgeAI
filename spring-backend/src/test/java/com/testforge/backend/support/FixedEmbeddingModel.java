package com.testforge.backend.support;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

/**
 * Embedding model with caller-chosen vectors (B-033, C-38). Tests pick vectors so that cosine
 * similarities are known exactly, which lets the margin and floor rules be checked without relying on
 * hash-based fakes. Unknown text fails loudly rather than getting a silent default.
 */
public class FixedEmbeddingModel implements EmbeddingModel {

    private final int dimensions;
    private final Map<String, float[]> vectors;

    public FixedEmbeddingModel(int dimensions, Map<String, float[]> vectors) {
        this.dimensions = dimensions;
        this.vectors = Map.copyOf(vectors);
    }

    @Override
    public EmbeddingResponse call(EmbeddingRequest request) {
        List<Embedding> results = new ArrayList<>();
        int index = 0;
        for (String text : request.getInstructions()) {
            results.add(new Embedding(vectorFor(text), index++));
        }
        return new EmbeddingResponse(results);
    }

    @Override
    public float[] embed(Document document) {
        return vectorFor(document.getText());
    }

    @Override
    public int dimensions() {
        return dimensions;
    }

    private float[] vectorFor(String text) {
        float[] vector = vectors.get(text);
        if (vector == null) {
            throw new IllegalStateException("no fixed vector registered for this text");
        }
        return vector;
    }
}
