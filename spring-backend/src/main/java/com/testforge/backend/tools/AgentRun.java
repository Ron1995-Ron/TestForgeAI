package com.testforge.backend.tools;

import com.testforge.backend.tools.TestRunner.TestRunResult;
import org.springframework.ai.chat.model.ToolContext;

/**
 * What one agent request produced (B-054, B-057). The tools record the last set that passed validation and the
 * last run. The agent service reads them after the model finishes. Like the budget, it lives in the request's
 * {@link ToolContext}.
 */
public final class AgentRun {

    /** Key under which the run state is stored in the tool context. */
    public static final String CONTEXT_KEY = "run";

    private volatile GeneratedTestSet tests;
    private volatile TestRunResult run;

    public void recordValidTests(GeneratedTestSet set) {
        this.tests = set;
    }

    public void recordRun(TestRunResult result) {
        this.run = result;
    }

    /** The last set that passed validation, or null. */
    public GeneratedTestSet tests() {
        return tests;
    }

    /** The last run, or null. */
    public TestRunResult run() {
        return run;
    }

    public static AgentRun from(ToolContext context) {
        Object run = context == null ? null : context.getContext().get(CONTEXT_KEY);
        if (!(run instanceof AgentRun found)) {
            throw new IllegalStateException("tool call without a run state");
        }
        return found;
    }
}
