package com.testforge.backend.chat;

import com.testforge.backend.config.EmbeddingProperties;
import com.testforge.backend.config.KnowledgeProperties;
import com.testforge.backend.config.ChatModelConfig.OpenRouterKeyStatus;
import com.testforge.backend.config.RagConfig;
import com.testforge.backend.ingest.KnowledgeBaseGuard;
import com.testforge.backend.ingest.Ledger;
import com.testforge.backend.support.FakeChatModel;
import com.testforge.backend.support.FixedEmbeddingModel;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.chat.prompt.PromptTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wires the grounded-answer slice without Spring (B-033 to B-036, C-38). It uses the real
 * {@link com.testforge.backend.ingest.KnowledgeBaseGuard}, the real grounding template from {@code prompts/grounded-qa.st}, and the real
 * advisor factory from {@link RagConfig}. Only the chat model and the embedding model are fakes.
 */
public final class GroundedHarness {

    public static final String Q = "what locks an account";

    final Path dataDir;
    final FixedEmbeddingModel embeddings;
    final SimpleVectorStore store;
    final Ledger ledger;
    final FakeChatModel model;
    public final GroundedAnswerService service;
    final KnowledgeProperties knowledge;

    public GroundedHarness(Map<String, float[]> vectors, String... replies) {
        this(vectors, true, replies);
    }

    GroundedHarness(Map<String, float[]> vectors, boolean keyConfigured, String... replies) {
        try {
            this.dataDir = Files.createTempDirectory("testforge-grounded-");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        this.embeddings = new FixedEmbeddingModel(3, vectors);
        this.store = SimpleVectorStore.builder(embeddings).build();
        this.knowledge = new KnowledgeProperties(dataDir, 10_485_760L, 5, 20, 0.20,
                Map.of("primary", com.testforge.backend.support.IngestFixtures.PRIMARY,
                        "fallback", com.testforge.backend.support.IngestFixtures.FALLBACK), 0.15);
        this.ledger = new Ledger(knowledge, JsonMapper.builder().build());
        KnowledgeBaseGuard guard = new KnowledgeBaseGuard(ledger,
                new EmbeddingProperties("openrouter", "openai/text-embedding-3-small", 1536));
        this.model = new FakeChatModel(replies);
        ChatClient chat = ChatClient.builder(model).build();
        PromptTemplate template = RagConfig.groundedPromptTemplate();
        this.service = new GroundedAnswerService(store, guard, chat,
                new RagConfig().groundedAdvisorFactory(store, template),
                new OpenRouterKeyStatus(keyConfigured), knowledge, JsonMapper.builder().build());
    }

    public void add(String text, String source, int position) {
        store.add(List.of(new Document(UUID.randomUUID().toString(), text, Map.of(
                "source", source,
                "title", source,
                "docType", "OTHER",
                "position", position,
                "tokenCount", 10))));
    }

    public static String reply(boolean answerable, String answer) {
        return "{\"answerable\": " + answerable + ", \"answer\": \"" + answer + "\"}";
    }

    static final String ABSTAIN = "The knowledge base does not contain this information.";

}
