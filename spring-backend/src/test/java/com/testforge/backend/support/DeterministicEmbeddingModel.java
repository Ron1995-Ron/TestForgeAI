package com.testforge.backend.support;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;

/**
 * Offline embedding model for tests (B-016, C-38). Vectors are derived from SHA-256 of the text, so the
 * same text always gives the same vector and no network or key is needed. Calls can be made to fail
 * to test all-or-nothing behaviour (FR-011).
 */
public class DeterministicEmbeddingModel implements EmbeddingModel {

    private final int dimensions;
    private final AtomicBoolean failNextCalls = new AtomicBoolean(false);

    public DeterministicEmbeddingModel(int dimensions) {
        if (dimensions <= 0) {
            throw new IllegalArgumentException("dimensions must be positive");
        }
        this.dimensions = dimensions;
    }

    /** When set, every embedding call throws, as an unreachable provider would. */
    public void setFailing(boolean failing) {
        failNextCalls.set(failing);
    }

    @Override
    public int dimensions() {
        return dimensions;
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

    private float[] vectorFor(String text) {
        if (failNextCalls.get()) {
            throw new IllegalStateException("simulated embedding provider outage");
        }
        byte[] seed = sha256(text);
        float[] vector = new float[dimensions];
        double norm = 0;
        for (int i = 0; i < dimensions; i++) {
            int b = seed[(i * 31) % seed.length] & 0xff;
            vector[i] = b + (i % 7); // non-negative, so cosine scores are >= 0 for threshold-all searches
            norm += vector[i] * vector[i];
        }
        norm = Math.sqrt(norm);
        if (norm == 0) {
            norm = 1;
        }
        for (int i = 0; i < dimensions; i++) {
            vector[i] = (float) (vector[i] / norm);
        }
        return vector;
    }

    private static byte[] sha256(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
