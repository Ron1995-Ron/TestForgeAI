package com.testforge.backend.spike;

import static org.assertj.core.api.Assertions.assertThat;

import com.testforge.backend.support.DeterministicEmbeddingModel;
import com.testforge.backend.support.FakeChatModel;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.SimpleVectorStore;

/**
 * Spike S2 (plan.md Spikes, research R-08): does {@code QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS}
 * populate on the non-streaming {@code .call()} path, so citations can be read from the response?
 *
 * <p>Offline: an in-memory store, the deterministic embedding model, and a scripted chat model, so no
 * network or key is needed (C-38). This is a spike, not a Phase 5 task. The B-033 to B-036 tests
 * still have to be written.
 */
class QuestionAnswerSpikeS2Test {

    private static final String QUESTION = "How many failed sign-in attempts lock an account?";
    private static final String LOGIN = "After five consecutive failed attempts the account is locked for thirty minutes.";

    @Test
    void retrievedDocumentsArePopulatedOnCallPath() {
        DeterministicEmbeddingModel embeddings = new DeterministicEmbeddingModel(1536);
        SimpleVectorStore store = SimpleVectorStore.builder(embeddings).build();
        String id = UUID.randomUUID().toString();
        store.add(List.of(new Document(id, LOGIN, Map.of(
                "source", "login-spec.md", "title", "login-spec.md", "position", 0, "docType", "OTHER", "tokenCount", 20))));

        FakeChatModel model = new FakeChatModel("Five failed attempts lock the account. [login-spec.md]");
        ChatClient client = ChatClient.builder(model)
                .defaultAdvisors(QuestionAnswerAdvisor.builder(store)
                        .searchRequest(SearchRequest.builder().similarityThreshold(0.0).topK(5).build())
                        .build())
                .build();

        ChatClientResponse response = client.prompt().user(QUESTION).call().chatClientResponse();

        Object retrieved = response.context().get(QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS);
        assertThat(retrieved).isInstanceOf(List.class);
        @SuppressWarnings("unchecked")
        List<Document> documents = (List<Document>) retrieved;
        assertThat(documents).extracting(Document::getId).containsExactly(id);
        assertThat(documents.get(0).getMetadata()).containsEntry("source", "login-spec.md");

        String sentToModel = model.receivedPrompts().get(0).getContents();
        assertThat(sentToModel).contains(LOGIN);
    }
}
