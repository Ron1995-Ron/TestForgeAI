package com.testforge.backend.web;

import com.testforge.backend.chat.GroundedAnswerService;
import com.testforge.backend.chat.GroundedAnswerService.Answer;
import com.testforge.backend.chat.GroundedAnswerService.Citation;
import com.testforge.backend.chat.GroundedAnswerService.Turn;
import com.testforge.backend.error.ApiException;
import com.testforge.backend.error.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /api/chat} (B-041, FR-016 to FR-019). ANSWER mode returns a grounded answer or an
 * abstention. The request body and the response body match contracts/backend-api.yaml.
 *
 * <p>TEST_GENERATION is not available yet (US4 has not been built). Until then it returns
 * INVALID_REQUEST. {@code toolCalls} is always empty in this slice.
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

    public record ChatResponse(
            Mode mode,
            String answer,
            boolean abstained,
            List<Citation> sources,
            List<ToolCallRecord> toolCalls) {}

    public record ToolCallRecord(String tool, String argumentsSummary, String outcome) {}

    private final GroundedAnswerService grounded;

    public ChatController(GroundedAnswerService grounded) {
        this.grounded = grounded;
    }

    @PostMapping(path = "/api/chat", consumes = "application/json", produces = "application/json")
    public ChatResponse chat(@RequestBody ChatRequest request) {
        if (request == null) {
            throw new ApiException(ErrorCode.INVALID_REQUEST, "The request body is required.");
        }
        if (request.mode() == Mode.TEST_GENERATION) {
            throw new ApiException(ErrorCode.INVALID_REQUEST,
                    "TEST_GENERATION is not available yet. Use mode ANSWER.");
        }
        Answer answer = grounded.answer(request.message(), toTurns(request.history()));
        return new ChatResponse(Mode.ANSWER, answer.answer(), answer.abstained(), answer.sources(), List.of());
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
