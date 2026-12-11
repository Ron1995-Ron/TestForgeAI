package com.testforge.backend.tools;

import com.testforge.backend.error.ApiException;
import com.testforge.backend.error.ErrorCode;
import com.testforge.backend.tools.TestRunner.TestCaseResult;
import com.testforge.backend.tools.TestRunner.TestRunResult;
import com.testforge.backend.tools.ToolBudget.ToolOutcome;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/**
 * The two {@code @Tool} methods the agent may call (B-055, C-35, C-36, FR-021, FR-024, FR-029). Each call
 * takes one unit of the request's budget first, so a refused call still counts (B-054). The result returned to
 * the model is bounded. Errors come back as text, never as stack traces or provider messages.
 *
 * <p>{@code runGeneratedTest} checks the sources before any workspace exists, then checks the target host
 * against the allowlist, and only then runs Maven.
 */
public class PlaywrightTools {

    private static final Logger log = LoggerFactory.getLogger(PlaywrightTools.class);
    static final int MAX_TOOL_OUTPUT_CHARS = 6_000;

    private final AllowlistGuard guard;
    private final DomInspector inspector;
    private final TestRunner runner;

    public PlaywrightTools(AllowlistGuard guard, DomInspector inspector, TestRunner runner) {
        this.guard = guard;
        this.inspector = inspector;
        this.runner = runner;
    }

    @Tool(name = "inspectDom", description = "Open a page in headless Chromium and list its interactive elements "
            + "(role, accessible name, label, test ID). Call this before you write any locator. You may only "
            + "inspect loopback hosts and configured hosts. Never describe a page from memory.")
    public String inspectDom(
            @ToolParam(description = "Absolute http or https URL of the page to inspect") String url,
            ToolContext context) {
        ToolBudget budget = ToolBudget.from(context);
        String arguments = "url=" + redact(url);
        if (!budget.tryConsume()) {
            budget.record("inspectDom", arguments, ToolOutcome.BUDGET_EXHAUSTED);
            return "BUDGET_EXHAUSTED: the tool-call budget for this request is used up. Do not call tools again.";
        }
        try {
            DomInspector.Inspection inspection = inspector.inspect(url);
            budget.record("inspectDom", arguments, ToolOutcome.OK);
            return "url: " + inspection.url() + "\nhost: " + inspection.host()
                    + "\nallowedBy: " + inspection.allowedBy()
                    + "\nblockedRequests: " + inspection.blockedRequests()
                    + "\ntruncated: " + inspection.truncated()
                    + "\nelements:\n" + inspection.summary();
        } catch (ApiException e) {
            if (e.code() == ErrorCode.HOST_NOT_ALLOWED) {
                budget.record("inspectDom", arguments, ToolOutcome.HOST_NOT_ALLOWED);
                return "HOST_NOT_ALLOWED: this host is not on the allowlist. Allowed hosts: "
                        + String.join(", ", e.allowedHosts()) + ". No request was sent.";
            }
            budget.record("inspectDom", arguments, ToolOutcome.ERROR);
            return "ERROR: the page could not be inspected.";
        } catch (RuntimeException e) {
            log.warn("inspectDom failed errorType={}", e.getClass().getSimpleName());
            budget.record("inspectDom", arguments, ToolOutcome.ERROR);
            return "ERROR: the page could not be inspected (" + e.getClass().getSimpleName() + ").";
        }
    }

    @Tool(name = "runGeneratedTest", description = "Compile and run a Page class and a Test class with Maven and "
            + "Playwright against the target URL. Pass the complete Java source of each file. Both must declare "
            + "the same package line, use the named framework only, and contain no Thread.sleep or fixed waits. "
            + "Returns the outcome and the per-test results.")
    public String runGeneratedTest(
            @ToolParam(description = "Feature name in PascalCase, for example Login") String featureName,
            @ToolParam(description = "Complete Java source of the Page class") String pageSource,
            @ToolParam(description = "Complete Java source of the Test class") String testSource,
            @ToolParam(description = "JUNIT5 or TESTNG") String framework,
            @ToolParam(description = "Java package, for example com.testforge.automation") String javaPackage,
            @ToolParam(description = "Absolute http or https URL the tests drive") String targetUrl,
            ToolContext context) {
        ToolBudget budget = ToolBudget.from(context);
        AgentRun run = AgentRun.from(context);
        String arguments = "feature=" + featureName + ", framework=" + framework + ", package=" + javaPackage
                + ", pageChars=" + length(pageSource) + ", testChars=" + length(testSource)
                + ", target=" + redact(targetUrl);
        if (!budget.tryConsume()) {
            budget.record("runGeneratedTest", arguments, ToolOutcome.BUDGET_EXHAUSTED);
            return "BUDGET_EXHAUSTED: the tool-call budget for this request is used up. Do not call tools again.";
        }

        TestFramework parsed;
        try {
            parsed = TestFramework.parse(framework);
        } catch (IllegalArgumentException e) {
            budget.record("runGeneratedTest", arguments, ToolOutcome.VALIDATION_FAILED);
            return "VALIDATION_FAILED (rule FRAMEWORK): framework must be JUNIT5 or TESTNG.";
        }
        GeneratedTestSet set = new GeneratedTestSet(featureName, parsed, javaPackage, pageSource, testSource);
        GeneratedTestValidator.Result validation = GeneratedTestValidator.validate(set);
        if (!validation.valid()) {
            budget.record("runGeneratedTest", arguments, ToolOutcome.VALIDATION_FAILED);
            return "VALIDATION_FAILED (rule " + validation.rule() + "): " + validation.message()
                    + " Fix the sources and call runGeneratedTest again.";
        }
        if (!guard.check(AllowlistGuard.hostOf(targetUrl)).allowed()) {
            budget.record("runGeneratedTest", arguments, ToolOutcome.HOST_NOT_ALLOWED);
            return "HOST_NOT_ALLOWED: the target host is not on the allowlist. Allowed hosts: "
                    + String.join(", ", guard.allowedHostNames()) + ". No test was run.";
        }

        run.recordValidTests(set);
        TestRunResult result = runner.run(set, targetUrl);
        run.recordRun(result);
        budget.record("runGeneratedTest", arguments, ToolOutcome.OK);
        return describe(result);
    }

    /** The run as text for the model: outcome, per-test status, and the bounded end of the log. */
    static String describe(TestRunResult result) {
        StringBuilder text = new StringBuilder("outcome: ").append(result.outcome());
        if (!result.reason().isEmpty()) {
            text.append("\nreason: ").append(result.reason());
        }
        List<TestCaseResult> tests = result.tests();
        text.append("\ntests: ").append(tests.size());
        for (TestCaseResult test : tests) {
            text.append("\n- ").append(test.className()).append('.').append(test.name())
                    .append(' ').append(test.status());
            if (!test.message().isEmpty()) {
                text.append(": ").append(test.message().replace('\n', ' '));
            }
        }
        String output = result.output();
        if (!output.isEmpty()) {
            String tail = output.length() > MAX_TOOL_OUTPUT_CHARS
                    ? output.substring(output.length() - MAX_TOOL_OUTPUT_CHARS) : output;
            text.append("\nlog (tail):\n").append(tail);
        }
        return text.toString();
    }

    /** Scheme, host, port, and path only. The query and fragment can hold tokens, so they are dropped. */
    static String redact(String url) {
        if (url == null || url.isBlank()) {
            return "(empty)";
        }
        try {
            URI uri = new URI(url.trim());
            String port = uri.getPort() < 0 ? "" : ":" + uri.getPort();
            return uri.getScheme() + "://" + uri.getHost() + port + (uri.getRawPath() == null ? "" : uri.getRawPath());
        } catch (URISyntaxException e) {
            return "(invalid url)";
        }
    }

    private static int length(String value) {
        return value == null ? 0 : value.length();
    }
}
