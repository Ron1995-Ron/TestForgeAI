package com.testforge.backend.support;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import reactor.core.publisher.Flux;

/**
 * Scripted tool-calling model for offline agent tests (B-046, B-057, C-38). The user message carries a
 * plan such as {@code PLAN=INSPECT:3} (three inspectDom calls to a non-allowlisted host) or
 * {@code PLAN=RUNBAD:1} (one runGeneratedTest call whose sources are invalid). The model asks for the
 * next planned call until all are done, then answers "done".
 *
 * <p>The model only requests tool calls. {@code ChatClient} runs them through its {@code ToolCallingAdvisor}
 * with the request's ToolContext, as in production, and then calls the model again with the tool responses.
 * The number of tool responses already in the prompt tells this model which call comes next. No network is used.
 */
public class ScriptedToolModel implements ChatModel {

    private static final Pattern PLAN = Pattern.compile("PLAN=(INSPECT|RUNBAD):(\\d+)");
    private static final String INSPECT_ARGS = "{\"url\":\"http://example.com/login.html\"}";
    private static final String RUN_BAD_ARGS = "{\"featureName\":\"Login\",\"framework\":\"JUNIT5\","
            + "\"javaPackage\":\"com.testforge.automation\","
            + "\"pageSource\":\"package com.testforge.automation;\\npackage com.other;\\n\","
            + "\"testSource\":\"package com.testforge.automation;\\n\","
            + "\"targetUrl\":\"http://127.0.0.1:9/login.html\"}";

    private final AtomicInteger modelCalls = new AtomicInteger();
    private final List<Prompt> firstPrompts = new ArrayList<>();

    /** Number of times the chat client called this model (each tool round adds one). */
    public int modelCalls() {
        return modelCalls.get();
    }

    /** The prompts of the first model call of each request (no tool responses yet). */
    public synchronized List<Prompt> firstPrompts() {
        return List.copyOf(firstPrompts);
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        modelCalls.incrementAndGet();
        if (toolResponseCount(prompt) == 0) {
            synchronized (this) {
                firstPrompts.add(prompt);
            }
        }
        return nextResponse(prompt, planOf(prompt));
    }

    /**
     * Tool-capable options, as {@code OpenAiChatModel.getOptions()} returns. ChatClient starts from this value, and
     * its ToolCallingAdvisor runs tools only when the options are a {@code ToolCallingChatOptions}. Without this
     * override the tools never run.
     */
    @Override
    public ChatOptions getOptions() {
        return ToolCallingChatOptions.builder().build();
    }

    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
        return Flux.just(call(prompt));
    }

    private static ChatResponse nextResponse(Prompt current, String plan) {
        if (plan == null) {
            return text("done");
        }
        Matcher matcher = PLAN.matcher(plan);
        if (!matcher.matches()) {
            return text("done");
        }
        int planned = Integer.parseInt(matcher.group(2));
        int done = toolResponseCount(current);
        if (done >= planned) {
            return text("done");
        }
        String tool = "INSPECT".equals(matcher.group(1)) ? "inspectDom" : "runGeneratedTest";
        String args = "INSPECT".equals(matcher.group(1)) ? INSPECT_ARGS : RUN_BAD_ARGS;
        AssistantMessage message = AssistantMessage.builder()
                .content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall("call-" + done, "function", tool, args)))
                .build();
        return new ChatResponse(List.of(new Generation(message)));
    }

    private static String planOf(Prompt prompt) {
        for (Message message : prompt.getInstructions()) {
            if (message.getMessageType() == MessageType.USER && message.getText() != null
                    && PLAN.matcher(message.getText()).find()) {
                Matcher matcher = PLAN.matcher(message.getText());
                matcher.find();
                return matcher.group();
            }
        }
        return null;
    }

    private static int toolResponseCount(Prompt prompt) {
        int count = 0;
        for (Message message : prompt.getInstructions()) {
            if (message instanceof ToolResponseMessage responses) {
                count += responses.getResponses().size();
            }
        }
        return count;
    }

    private static ChatResponse text(String content) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(content))));
    }
}
