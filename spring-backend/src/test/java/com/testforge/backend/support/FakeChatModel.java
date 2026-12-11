package com.testforge.backend.support;

import java.util.ArrayList;
import java.util.List;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

/**
 * Scripted chat model for offline tests (B-016, C-38). Replies come from a queue in order. Every
 * prompt it receives is recorded, so tests can check what was sent (for example, retrieved context).
 */
public class FakeChatModel implements ChatModel {

    private final List<String> replies = new ArrayList<>();
    private final List<Prompt> received = new ArrayList<>();

    public FakeChatModel(String... scriptedReplies) {
        replies.addAll(List.of(scriptedReplies));
    }

    public synchronized void enqueue(String reply) {
        replies.add(reply);
    }

    public synchronized List<Prompt> receivedPrompts() {
        return List.copyOf(received);
    }

    @Override
    public synchronized ChatResponse call(Prompt prompt) {
        received.add(prompt);
        String reply = replies.isEmpty() ? "" : replies.remove(0);
        return new ChatResponse(List.of(new Generation(new AssistantMessage(reply))));
    }

    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
        return Flux.just(call(prompt));
    }
}
