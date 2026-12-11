package com.testforge.backend.web;

import com.testforge.backend.chat.AgentService;
import com.testforge.backend.chat.GroundedAnswerService;
import com.testforge.backend.chat.GroundedAnswerService.Answer;
import com.testforge.backend.chat.GroundedAnswerService.Citation;
import com.testforge.backend.chat.GroundedAnswerService.Turn;
import com.testforge.backend.error.ApiException;
import com.testforge.backend.error.ErrorCode;
import com.testforge.backend.tools.GeneratedTestSet;
import com.testforge.backend.tools.TestRunner.TestCaseResult;
import com.testforge.backend.tools.TestRunner.TestRunResult;
import com.testforge.backend.tools.ToolBudget.ToolCallRecord;
import java.util.ArrayList;
import java.util.List;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /api/chat} (B-041, B-058, FR-016 to FR-019, FR-024 to FR-029). ANSWER mode returns a grounded
 * answer or an abstention. TEST_GENERATION runs the agent: it inspects the page, generates Page and Test
 * sources, runs them, and returns the result. The request and response bodies match
 * contracts/backend-api.yaml.
 */
@RestController
public class ChatController {

    /** The two modes in contracts/backend-api.yaml. Unknown values fail when the body is bound. */
    public enum Mode { ANSWER, TEST_GENERATION }

    /** Request body. {@code mode} defaults to ANSWER. The model is never a request field (C-29). */
    public record ChatRequest(
            String message,
            List<HistoryTurn> history,
            Mode mode,
            String targetUrl,
            String framework,
            String featureName,
            String javaPackage) {

        public ChatRequest {
            mode = mode == null ? Mode.ANSWER : mode;
        }
    }

    public record HistoryTurn(String role, String content) {}

    /**
     * Response body. {@code generatedTests} and {@code testRun} are present only for TEST_GENERATION.
     * A TEST_GENERATION request that produces no valid set returns 422 instead of this body.
     */
    public record ChatResponse(
            Mode mode,
            String answer,
            boolean abstained,
            List<Citation> sources,
            List<ToolCallView> toolCalls,
            GeneratedTestSet generatedTests,
            TestRunView testRun) {

        /** ANSWER-mode response: no generated tests and no run. */
        static ChatResponse answer(String answer, boolean abstained, List<Citation> sources) {
            return new ChatResponse(Mode.ANSWER, answer, abstained, sources, List.of(), null, null);
        }
    }

    /** Contract ToolCallRecord: the tool, a safe argument summary, and the outcome name. */
    public record ToolCallView(String tool, String argumentsSummary, String outcome) {

        static ToolCallView of(ToolCallRecord record) {
            return new ToolCallView(record.tool(), record.argumentsSummary(), record.outcome().name());
        }
    }

    /**
     * Contract TestRun. {@code reason} is null when the run passed (contracts/backend-api.yaml: TestRun.reason).
     */
    public record TestRunView(
            String outcome,
            List<TestCaseResult> tests,
            String output,
            long durationMs,
            boolean workspaceRemoved,
            String reason) {

        static TestRunView of(TestRunResult result) {
            String reason = result.reason() == null || result.reason().isBlank() ? null : result.reason();
            return new TestRunView(result.outcome().name(), result.tests(), result.output(),
                    result.durationMs(), result.workspaceRemoved(), reason);
        }
    }

    private final GroundedAnswerService grounded;
    private final AgentService agent;

    public ChatController(GroundedAnswerService grounded, AgentService agent) {
        this.grounded = grounded;
        this.agent = agent;
    }

    @PostMapping(path = "/api/chat", consumes = "application/json", produces = "application/json")
    public ChatResponse chat(@RequestBody ChatRequest request) {
        if (request == null) {
            throw new ApiException(ErrorCode.INVALID_REQUEST, "The request body is required.");
        }
        if (request.mode() == Mode.TEST_GENERATION) {
            return generate(request);
        }
        Answer answer = grounded.answer(request.message(), toTurns(request.history()));
        return ChatResponse.answer(answer.answer(), answer.abstained(), answer.sources());
    }

    private ChatResponse generate(ChatRequest request) {
        AgentService.Result result = agent.generate(new AgentService.GenerationRequest(
                request.message(), request.targetUrl(), request.featureName(), request.framework(),
                request.javaPackage()));
        if (result.tests() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "The agent did not produce a valid Page and Test pair. Try a clearer request or a simpler page.");
        }
        List<ToolCallView> calls = new ArrayList<>();
        for (ToolCallRecord record : result.toolCalls()) {
            calls.add(ToolCallView.of(record));
        }
        TestRunView run = result.testRun() == null ? null : TestRunView.of(result.testRun());
        return new ChatResponse(Mode.TEST_GENERATION, result.answer(), false, result.sources(), calls,
                result.tests(), run);
    }

    private static List<Turn> toTurns(List<HistoryTurn> history) {
        if (history == null) {
            return List.of();
        }
        List<Turn> turns = new ArrayList<>(history.size());
        for (HistoryTurn turn : history) {
            turns.add(turn == null ? null : new Turn(turn.role(), turn.content()));
        }
        return turns;
    }
}
