package com.testforge.backend.tools;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.ai.chat.model.ToolContext;

/**
 * The tool-call budget for one request (B-054, FR-029, C-36). It lives in the request's {@link ToolContext}, so
 * concurrent requests never share a count (spike S5). Every call is recorded with a summary that never holds
 * secrets, and the list is returned with the chat response.
 */
public final class ToolBudget {

    /** Key under which the budget is stored in the tool context. */
    public static final String CONTEXT_KEY = "budget";

    /** The outcomes in contracts/backend-api.yaml: ToolCallRecord.outcome. */
    public enum ToolOutcome { OK, HOST_NOT_ALLOWED, BUDGET_EXHAUSTED, VALIDATION_FAILED, ERROR }

    /** One tool call, as reported to the client (ToolCallRecord). */
    public record ToolCallRecord(String tool, String argumentsSummary, ToolOutcome outcome) {
    }

    private final AtomicInteger remaining;
    private final List<ToolCallRecord> calls = new ArrayList<>();

    /** A budget of {@code maximum} calls. Zero is allowed, so every call is refused. */
    public ToolBudget(int maximum) {
        if (maximum < 0) {
            throw new IllegalArgumentException("the tool-call budget cannot be negative");
        }
        this.remaining = new AtomicInteger(maximum);
    }

    /** Takes one call from the budget. Returns false, without changing anything, when none is left. */
    public boolean tryConsume() {
        while (true) {
            int current = remaining.get();
            if (current <= 0) {
                return false;
            }
            if (remaining.compareAndSet(current, current - 1)) {
                return true;
            }
        }
    }

    public int remaining() {
        return remaining.get();
    }

    public synchronized void record(String tool, String argumentsSummary, ToolOutcome outcome) {
        calls.add(new ToolCallRecord(tool, argumentsSummary, outcome));
    }

    public synchronized List<ToolCallRecord> calls() {
        return List.copyOf(calls);
    }

    /** The budget of the request that is making this call. Fails closed when it is missing. */
    public static ToolBudget from(ToolContext context) {
        Object budget = context == null ? null : context.getContext().get(CONTEXT_KEY);
        if (!(budget instanceof ToolBudget found)) {
            throw new IllegalStateException("tool call without a request budget");
        }
        return found;
    }
}
