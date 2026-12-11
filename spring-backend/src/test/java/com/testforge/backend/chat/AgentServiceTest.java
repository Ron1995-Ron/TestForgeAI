package com.testforge.backend.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.testforge.backend.chat.AgentService.GenerationRequest;
import com.testforge.backend.chat.AgentService.Result;
import com.testforge.backend.config.AgentProperties;
import com.testforge.backend.config.AllowlistProperties;
import com.testforge.backend.config.ChatModelConfig.OpenRouterKeyStatus;
import com.testforge.backend.config.KnowledgeProperties;
import com.testforge.backend.config.RunnerProperties;
import com.testforge.backend.error.ApiException;
import com.testforge.backend.error.ErrorCode;
import com.testforge.backend.ingest.KnowledgeBaseGuard;
import com.testforge.backend.support.IngestFixtures;
import com.testforge.backend.support.ScriptedToolModel;
import com.testforge.backend.tools.AllowlistGuard;
import com.testforge.backend.tools.BrowserLauncher;
import com.testforge.backend.tools.DomInspector;
import com.testforge.backend.tools.PlaywrightTools;
import com.testforge.backend.tools.TestRunner;
import com.testforge.backend.tools.ToolBudget.ToolCallRecord;
import com.testforge.backend.tools.ToolBudget.ToolOutcome;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.vectorstore.VectorStore;

/**
 * Offline checks for {@link AgentService} (B-057, B-043, B-046, C-35, C-36, C-38). The chat model is
 * {@link ScriptedToolModel}; the tools are real, and the browser is a launcher that fails if it is used.
 * Covers: refusal before any model call, KEY_MISSING without a call, input validation, invalid sources
 * leaving no valid tests, and the S5 check with two concurrent requests at ChatClient level.
 */
class AgentServiceTest {

    private static final String LOGIN_URL = "http://127.0.0.1:9/login.html";

    /** A launcher that must never run: the tests here do not reach a live browser. */
    private static final BrowserLauncher NO_BROWSER = () -> {
        throw new IllegalStateException("no browser in offline tests");
    };

    private static AgentService service(ScriptedToolModel model, int maxToolCalls, boolean keyConfigured) {
        AllowlistGuard allowlist = new AllowlistGuard(new AllowlistProperties(List.of()));
        DomInspector inspector = new DomInspector(allowlist, NO_BROWSER, 32_768);
        PlaywrightTools tools = new PlaywrightTools(allowlist, inspector,
                new TestRunner(new RunnerProperties(Duration.ofSeconds(120), 200_000)));
        KnowledgeProperties knowledge = new KnowledgeProperties(Path.of("./data"), 10_485_760L, 5, 20, 0.20,
                Map.of("primary", IngestFixtures.PRIMARY, "fallback", IngestFixtures.FALLBACK), 0.15);
        return new AgentService(
                ChatClient.builder(model).build(),
                mock(VectorStore.class),
                mock(KnowledgeBaseGuard.class),
                knowledge,
                new OpenRouterKeyStatus(keyConfigured),
                new AgentProperties(maxToolCalls, 32_768),
                allowlist,
                tools);
    }

    private static GenerationRequest request(String message, String targetUrl) {
        return new GenerationRequest(message, targetUrl, "login", "JUNIT5", null);
    }

    @Test
    void refusedTargetHostIsRejectedBeforeAnyModelCall() {
        ScriptedToolModel model = new ScriptedToolModel();
        AgentService agent = service(model, 10, true);

        assertThatThrownBy(() -> agent.generate(request("Write tests", "http://example.com/login.html")))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.HOST_NOT_ALLOWED);
                    assertThat(e.allowedHosts()).containsExactly("localhost", "127.0.0.1");
                });
        assertThat(model.modelCalls()).isZero();
    }

    @Test
    void missingKeyReturnsKeyMissingWithoutModelCall() {
        ScriptedToolModel model = new ScriptedToolModel();
        AgentService agent = service(model, 10, false);

        assertThatThrownBy(() -> agent.generate(request("Write tests", LOGIN_URL)))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.KEY_MISSING));
        assertThat(model.modelCalls()).isZero();
    }

    @Test
    void invalidInputsAreInvalidRequestWithoutModelCall() {
        ScriptedToolModel model = new ScriptedToolModel();
        AgentService agent = service(model, 10, true);

        assertInvalid(agent, new GenerationRequest("m", "ftp://127.0.0.1/x", "login", "JUNIT5", null));
        assertInvalid(agent, new GenerationRequest("m", "not a url", "login", "JUNIT5", null));
        assertInvalid(agent, new GenerationRequest("m", LOGIN_URL, "!!!", "JUNIT5", null));
        assertInvalid(agent, new GenerationRequest("m", LOGIN_URL, "login", "CUCUMBER", null));
        assertInvalid(agent, new GenerationRequest("m", LOGIN_URL, "login", "JUNIT5", "1bad.package"));
        assertInvalid(agent, new GenerationRequest("x".repeat(8001), LOGIN_URL, "login", "JUNIT5", null));
        assertThat(model.modelCalls()).isZero();
    }

    private static void assertInvalid(AgentService agent, GenerationRequest request) {
        assertThatThrownBy(() -> agent.generate(request))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_REQUEST));
    }

    @Test
    void invalidSourcesLeaveNoValidTestsAndRecordValidationFailed() {
        ScriptedToolModel model = new ScriptedToolModel();
        AgentService agent = service(model, 10, true);

        Result result = agent.generate(request("PLAN=RUNBAD:1", LOGIN_URL));

        assertThat(result.tests()).isNull();
        assertThat(result.testRun()).isNull();
        assertThat(result.toolCalls()).singleElement().satisfies(call -> {
            assertThat(call.tool()).isEqualTo("runGeneratedTest");
            assertThat(call.outcome()).isEqualTo(ToolOutcome.VALIDATION_FAILED);
        });
        assertThat(result.budgetExhausted()).isFalse();
    }

    /**
     * S5 at ChatClient level (spike S5, FR-029, C-36). Two requests run at the same time with budgets 1 and 3.
     * Each plans three inspectDom calls to a refused host. The small budget must stop after one call, and the
     * large budget must not be affected by it.
     */
    @Test
    void concurrentRequestsKeepSeparateBudgets() throws Exception {
        ScriptedToolModel model = new ScriptedToolModel();
        AgentService small = service(model, 1, true);
        AgentService large = service(model, 3, true);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Result> smallRun = pool.submit(() -> small.generate(request("PLAN=INSPECT:3", LOGIN_URL)));
            Future<Result> largeRun = pool.submit(() -> large.generate(request("PLAN=INSPECT:3", LOGIN_URL)));
            Result smallResult = smallRun.get(60, TimeUnit.SECONDS);
            Result largeResult = largeRun.get(60, TimeUnit.SECONDS);

            assertThat(outcomes(smallResult.toolCalls())).containsExactly(
                    ToolOutcome.HOST_NOT_ALLOWED, ToolOutcome.BUDGET_EXHAUSTED, ToolOutcome.BUDGET_EXHAUSTED);
            assertThat(smallResult.budgetExhausted()).isTrue();

            assertThat(outcomes(largeResult.toolCalls())).containsExactly(
                    ToolOutcome.HOST_NOT_ALLOWED, ToolOutcome.HOST_NOT_ALLOWED, ToolOutcome.HOST_NOT_ALLOWED);
            assertThat(largeResult.budgetExhausted()).isFalse();
        } finally {
            pool.shutdownNow();
        }
    }

    private static List<ToolOutcome> outcomes(List<ToolCallRecord> calls) {
        return calls.stream().map(ToolCallRecord::outcome).toList();
    }
}
