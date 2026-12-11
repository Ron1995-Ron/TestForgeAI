package com.testforge.backend.chat;

import com.testforge.backend.config.ChatModelConfig.OpenRouterKeyStatus;
import com.testforge.backend.config.KnowledgeProperties;
import com.testforge.backend.error.ApiException;
import com.testforge.backend.error.ErrorCode;
import com.testforge.backend.ingest.KnowledgeBaseGuard;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.vectorstore.QuestionAnswerAdvisor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Grounded answers for {@code POST /api/chat} in ANSWER mode (B-040, FR-016 to FR-018, C-34).
 *
 * <p>Order of work for one request (plan.md "Abstention and relevance"):
 * <ol>
 *   <li>Validate the message and history. Check that a key is configured (KEY_MISSING, no provider call).</li>
 *   <li>Run {@link KnowledgeBaseGuard} and retrieve the top K pieces at or above the similarity floor.
 *       If none passes, abstain with no model call.</li>
 *   <li>Compute {@code cutoff = max(floor, best - answer-margin)} and build a
 *       {@link QuestionAnswerAdvisor} for this request with that cutoff. The model is grounded only on
 *       pieces at or above the cutoff.</li>
 *   <li>Parse the model's JSON reply. Abstain when {@code answerable} is false, when the answer equals the
 *       abstain sentence, or when the reply cannot be parsed (fail closed).</li>
 *   <li>Otherwise list the sources the model was grounded on, deduplicated by (source, position). If
 *       that list is empty, abstain.</li>
 * </ol>
 *
 * <p>The whole request runs under a 120-second deadline (plan.md, Error Handling). History is sent as
 * messages and is not stored (FR-019). Logs carry counts and error types only, never message text,
 * piece text, or the key (FR-034, C-30).
 */
@Service
public class GroundedAnswerService {

    private static final Logger log = LoggerFactory.getLogger(GroundedAnswerService.class);

    /** The fixed FR-017 sentence. Returned verbatim on every abstention. */
    public static final String ABSTAIN_SENTENCE = "The knowledge base does not contain this information.";

    static final Duration DEADLINE = Duration.ofSeconds(120);
    static final int MAX_MESSAGE_CHARS = 8000;
    static final int MAX_HISTORY_TURNS = 20;

    /** One prior turn (contracts/backend-api.yaml: ChatRequest.history). Not persisted. */
    public record Turn(String role, String content) {}

    /** One cited piece (contracts/backend-api.yaml: Citation). */
    public record Citation(String source, String title, int position, String pieceId) {}

    /** The result of one grounded answer. {@code sources} is empty whenever {@code abstained} is true. */
    public record Answer(String answer, boolean abstained, List<Citation> sources) {}

    private record Reply(boolean answerable, String answer) {}

    private final VectorStore vectorStore;
    private final KnowledgeBaseGuard guard;
    private final ChatClient chat;
    private final Function<SearchRequest, QuestionAnswerAdvisor> advisorFactory;
    private final OpenRouterKeyStatus key;
    private final KnowledgeProperties knowledge;
    private final JsonMapper json;
    private final ExecutorService executor = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "grounded-answer");
        thread.setDaemon(true);
        return thread;
    });

    public GroundedAnswerService(
            VectorStore vectorStore,
            KnowledgeBaseGuard guard,
            ChatClient chat,
            Function<SearchRequest, QuestionAnswerAdvisor> advisorFactory,
            OpenRouterKeyStatus key,
            KnowledgeProperties knowledge,
            JsonMapper json) {
        this.vectorStore = vectorStore;
        this.guard = guard;
        this.chat = chat;
        this.advisorFactory = advisorFactory;
        this.key = key;
        this.knowledge = knowledge;
        this.json = json;
    }

    @PreDestroy
    void close() {
        executor.shutdownNow();
    }

    /** Answers one question from the knowledge base. Throws {@link ApiException} for every failure. */
    public Answer answer(String message, List<Turn> history) {
        List<Turn> turns = validate(message, history);
        if (!key.configured()) {
            throw new ApiException(ErrorCode.KEY_MISSING,
                    "OPENROUTER_API_KEY is not set. Set it in the environment or in .env, then restart the backend.");
        }
        return withDeadline(() -> doAnswer(message, turns));
    }

    private Answer doAnswer(String message, List<Turn> history) {
        List<Document> floorHits = retrieveAboveFloor(message);
        if (floorHits.isEmpty()) {
            log.info("chat abstained: no piece at or above the floor");
            return abstained();
        }
        double best = 0.0;
        for (Document hit : floorHits) {
            if (hit.getScore() != null) {
                best = Math.max(best, hit.getScore());
            }
        }
        double cutoff = Math.max(knowledge.similarityFloor(), best - knowledge.answerMargin());

        SearchRequest request = SearchRequest.builder()
                .query(message)
                .topK(knowledge.defaultTopK())
                .similarityThreshold(cutoff)
                .build();
        QuestionAnswerAdvisor advisor = advisorFactory.apply(request);

        ChatClientResponse response;
        try {
            response = chat.prompt()
                    .messages(toMessages(history))
                    .user(message)
                    .advisors(advisor)
                    .call()
                    .chatClientResponse();
        } catch (RuntimeException e) {
            log.warn("chat model call failed errorType={}", e.getClass().getSimpleName());
            throw new ApiException(ErrorCode.MODEL_UNAVAILABLE,
                    "The chat model is unavailable. Try again later.");
        }

        Reply reply = parseReply(replyText(response));
        if (reply == null || !reply.answerable() || reply.answer() == null || reply.answer().isBlank()
                || isAbstainSentence(reply.answer())) {
            log.info("chat abstained: model reported no answer in the retrieved text");
            return abstained();
        }
        List<Citation> sources = citations(response);
        if (sources.isEmpty()) {
            log.info("chat abstained: answer had no grounded sources");
            return abstained();
        }
        log.info("chat answered sources={}", sources.size());
        return new Answer(reply.answer().trim(), false, sources);
    }

    private List<Document> retrieveAboveFloor(String message) {
        guard.verify();
        try {
            return vectorStore.similaritySearch(SearchRequest.builder()
                    .query(message)
                    .topK(knowledge.defaultTopK())
                    .similarityThreshold(knowledge.similarityFloor())
                    .build());
        } catch (RuntimeException e) {
            log.warn("chat retrieval failed errorType={}", e.getClass().getSimpleName());
            throw new ApiException(ErrorCode.EMBEDDING_UNAVAILABLE,
                    "The knowledge base could not be searched. Try again later.");
        }
    }

    /** Runs the work under the request deadline. Timeouts map to RUN_TIMEOUT (504). */
    private Answer withDeadline(Supplier<Answer> work) {
        Future<Answer> future = executor.submit(work::get);
        try {
            return future.get(DEADLINE.toSeconds(), java.util.concurrent.TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            log.warn("chat deadline exceeded");
            throw new ApiException(ErrorCode.RUN_TIMEOUT,
                    "The answer did not finish within 120 seconds. Try a shorter question.");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof ApiException api) {
                throw api;
            }
            log.error("chat failed unexpectedly errorType={}", e.getCause() == null ? "unknown"
                    : e.getCause().getClass().getSimpleName());
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "An internal error occurred.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "An internal error occurred.");
        }
    }

    static List<Turn> validate(String message, List<Turn> history) {
        if (message == null || message.isBlank() || message.length() > MAX_MESSAGE_CHARS) {
            throw new ApiException(ErrorCode.INVALID_REQUEST, "message must be 1 to 8000 characters.");
        }
        List<Turn> turns = history == null ? List.of() : history;
        if (turns.size() > MAX_HISTORY_TURNS) {
            throw new ApiException(ErrorCode.INVALID_REQUEST, "history may hold at most 20 turns.");
        }
        for (Turn turn : turns) {
            if (turn == null || turn.role() == null
                    || !(turn.role().equals("user") || turn.role().equals("assistant"))) {
                throw new ApiException(ErrorCode.INVALID_REQUEST, "history roles must be user or assistant.");
            }
            if (turn.content() == null || turn.content().length() > MAX_MESSAGE_CHARS) {
                throw new ApiException(ErrorCode.INVALID_REQUEST, "history content must be at most 8000 characters.");
            }
        }
        return turns;
    }

    private static List<Message> toMessages(List<Turn> history) {
        List<Message> messages = new ArrayList<>();
        for (Turn turn : history) {
            messages.add(turn.role().equals("user")
                    ? new UserMessage(turn.content())
                    : new AssistantMessage(turn.content()));
        }
        return messages;
    }

    private static String replyText(ChatClientResponse response) {
        if (response == null || response.chatResponse() == null || response.chatResponse().getResult() == null) {
            return null;
        }
        return response.chatResponse().getResult().getOutput().getText();
    }

    /** Parses {@code {"answerable": boolean, "answer": string}}. Returns null when the reply does not fit. */
    Reply parseReply(String raw) {
        if (raw == null) {
            return null;
        }
        String text = stripCodeFence(raw.trim());
        try {
            JsonNode node = json.readTree(text);
            if (node == null || !node.isObject()) {
                return null;
            }
            JsonNode answerable = node.get("answerable");
            JsonNode answer = node.get("answer");
            if (answerable == null || !answerable.isBoolean() || answer == null || !answer.isString()) {
                return null;
            }
            return new Reply(answerable.booleanValue(), answer.stringValue());
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String stripCodeFence(String text) {
        if (!text.startsWith("```")) {
            return text;
        }
        int firstBreak = text.indexOf('\n');
        String body = firstBreak < 0 ? "" : text.substring(firstBreak + 1);
        int fence = body.lastIndexOf("```");
        return (fence >= 0 ? body.substring(0, fence) : body).trim();
    }

    static boolean isAbstainSentence(String answer) {
        return answer.trim().toLowerCase(Locale.ROOT).equals(ABSTAIN_SENTENCE.toLowerCase(Locale.ROOT));
    }

    /** Citations from the advisor's retrieved documents, deduplicated by (source, position). */
    private static List<Citation> citations(ChatClientResponse response) {
        if (response == null || response.context() == null) {
            return List.of();
        }
        Object retrieved = response.context().get(QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS);
        if (!(retrieved instanceof List<?> documents)) {
            return List.of();
        }
        Map<String, Citation> unique = new LinkedHashMap<>();
        for (Object item : documents) {
            if (!(item instanceof Document document)) {
                continue;
            }
            Map<String, Object> metadata = document.getMetadata();
            String source = stringValue(metadata.get("source"));
            int position = metadata.get("position") instanceof Number number ? number.intValue() : 0;
            unique.putIfAbsent(source + "\u001F" + position,
                    new Citation(source, stringValue(metadata.get("title")), position, document.getId()));
        }
        return List.copyOf(unique.values());
    }

    private static String stringValue(Object value) {
        return value == null ? "" : value.toString();
    }

    private static Answer abstained() {
        return new Answer(ABSTAIN_SENTENCE, true, List.of());
    }
}
