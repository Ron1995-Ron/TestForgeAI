package com.testforge.backend.support;

import static com.testforge.backend.support.IngestFixtures.FALLBACK;
import static com.testforge.backend.support.IngestFixtures.PRIMARY;

import com.testforge.backend.config.EmbeddingProperties;
import com.testforge.backend.config.KnowledgeProperties;
import com.testforge.backend.ingest.IngestionService;
import com.testforge.backend.ingest.KnowledgeBaseGuard;
import com.testforge.backend.ingest.Ledger;
import java.nio.file.Path;
import java.util.Map;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wires the ingest slice without Spring, using an in-memory {@link SimpleVectorStore} and the
 * deterministic embedding model (C-38: offline).
 */
public final class IngestHarness {

    public final DeterministicEmbeddingModel embeddings;
    public final SimpleVectorStore store;
    public final Ledger ledger;
    public final IngestionService service;

    public IngestHarness(Path dataDir) {
        this(dataDir, new EmbeddingProperties("openrouter", "openai/text-embedding-3-small", 1536),
                new DeterministicEmbeddingModel(1536));
    }

    public IngestHarness(Path dataDir, EmbeddingProperties embedding, DeterministicEmbeddingModel model) {
        this.embeddings = model;
        this.store = SimpleVectorStore.builder(model).build();
        KnowledgeProperties knowledge = new KnowledgeProperties(
                dataDir, 10_485_760L, 5, 20, 0.20, Map.of("primary", PRIMARY, "fallback", FALLBACK), 0.15);
        this.ledger = new Ledger(knowledge, JsonMapper.builder().build());
        this.service = new IngestionService(store, ledger, new KnowledgeBaseGuard(ledger, embedding), knowledge, embedding);
    }
}
