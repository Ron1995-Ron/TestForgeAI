package com.testforge.backend.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.testforge.backend.config.AgentProperties;
import com.testforge.backend.config.AllowlistProperties;
import com.testforge.backend.tools.ToolBudget.ToolCallRecord;
import com.testforge.backend.tools.ToolBudget.ToolOutcome;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;

/**
 * Per-request tool budget (B-046, FR-029, C-36) and the S5 check: two requests with different budgets, run
 * at the same time, must keep separate counts.
 */
class ToolBudgetTest {

    private static final String REFUSED = "https://example.com/login";

    @Test
    void theBudgetStartsAtTheConfiguredMaximumAndDecrementsPerCall() {
        int configured = new AgentProperties(10, 32768).maxToolCalls();
        ToolBudget budget = new ToolBudget(configured);

        assertThat(budget.remaining()).isEqualTo(10);
        assertThat(budget.tryConsume()).isTrue();
        assertThat(budget.remaining()).isEqualTo(9);
    }

    @Test
    void atZeroAToolReturnsBudgetExhaustedAndDoesNotExecute() {
        DomInspector inspector = mock(DomInspector.class);
        when(inspector.inspect(anyString())).thenReturn(inspection());
        PlaywrightTools tools = new PlaywrightTools(guard(), inspector, mock(TestRunner.class));
        ToolBudget budget = new ToolBudget(1);
        ToolContext context = new ToolContext(Map.of(ToolBudget.CONTEXT_KEY, budget));

        tools.inspectDom("http://127.0.0.1:8080/login.html", context);
        String second = tools.inspectDom("http://127.0.0.1:8080/login.html", context);

        verify(inspector, times(1)).inspect(anyString());
        assertThat(second).contains("BUDGET_EXHAUSTED");
        assertThat(budget.remaining()).isZero();
        assertThat(budget.calls()).extracting(ToolCallRecord::outcome)
                .containsExactly(ToolOutcome.OK, ToolOutcome.BUDGET_EXHAUSTED);
    }

    @Test
    void budgetExhaustedCallsDoNotReachTheBrowserEvenForAnAllowedHost() {
        DomInspector inspector = mock(DomInspector.class);
        PlaywrightTools tools = new PlaywrightTools(guard(), inspector, mock(TestRunner.class));
        ToolContext context = new ToolContext(Map.of(ToolBudget.CONTEXT_KEY, new ToolBudget(0)));

        tools.inspectDom("http://127.0.0.1:8080/login.html", context);

        verifyNoInteractions(inspector);
    }

    @Test
    void concurrentRequestsWithDifferentBudgetsKeepSeparateCounts() throws Exception {
        // Real allowlist and inspector: a refused host never reaches the launcher, so this runs offline.
        DomInspector inspector = new DomInspector(guard(), () -> {
            throw new AssertionError("a refused host must not launch a browser");
        }, 32768);
        PlaywrightTools tools = new PlaywrightTools(guard(), inspector, mock(TestRunner.class));
        ToolBudget small = new ToolBudget(2);
        ToolBudget large = new ToolBudget(5);
        ToolContext smallContext = new ToolContext(Map.of(ToolBudget.CONTEXT_KEY, small));
        ToolContext largeContext = new ToolContext(Map.of(ToolBudget.CONTEXT_KEY, large));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<?>> futures = new ArrayList<>();
            futures.add(pool.submit(callsWith(tools, smallContext, 4)));
            futures.add(pool.submit(callsWith(tools, largeContext, 4)));
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(small.remaining()).isZero();
        assertThat(small.calls()).extracting(ToolCallRecord::outcome).containsExactlyInAnyOrder(
                ToolOutcome.HOST_NOT_ALLOWED, ToolOutcome.HOST_NOT_ALLOWED,
                ToolOutcome.BUDGET_EXHAUSTED, ToolOutcome.BUDGET_EXHAUSTED);
        assertThat(large.remaining()).isEqualTo(1);
        assertThat(large.calls()).extracting(ToolCallRecord::outcome).containsOnly(ToolOutcome.HOST_NOT_ALLOWED);
        assertThat(large.calls()).hasSize(4);
    }

    private static Callable<Void> callsWith(PlaywrightTools tools, ToolContext context, int times) {
        return () -> {
            for (int i = 0; i < times; i++) {
                tools.inspectDom(REFUSED, context);
            }
            return null;
        };
    }

    private static AllowlistGuard guard() {
        return new AllowlistGuard(new AllowlistProperties(List.of()));
    }

    private static DomInspector.Inspection inspection() {
        return new DomInspector.Inspection("http://127.0.0.1:8080/login.html", "127.0.0.1",
                AllowlistGuard.AllowedBy.LOOPBACK, "- button \"Sign in\"", false, 0);
    }
}
