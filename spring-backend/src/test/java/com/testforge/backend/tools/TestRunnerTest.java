package com.testforge.backend.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.testforge.backend.config.RunnerProperties;
import com.testforge.backend.support.FakeProcess;
import com.testforge.backend.tools.TestRunner.ProcessStarter;
import com.testforge.backend.tools.TestRunner.RunOutcome;
import com.testforge.backend.tools.TestRunner.TestCaseResult;
import com.testforge.backend.tools.TestRunner.TestRunResult;
import com.testforge.backend.tools.TestRunner.TestStatus;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The Java port of the run controls in services/test_runner.py (B-047, FR-026 to FR-028, FR-030, C-27, C-35).
 * Maven is replaced by a stub process starter. The stub writes the Surefire reports that Maven would write,
 * so the parsing, status mapping, and cleanup all run for real.
 */
class TestRunnerTest {

    private static final String PKG = "com.testforge.automation";
    private static final String URL = "http://127.0.0.1:8080/login.html";
    private static final String PAGE = "package com.testforge.automation;\npublic class LoginPage { }\n";
    private static final String TEST = "package com.testforge.automation;\npublic class LoginTest { }\n";
    private static final Path MVN = Path.of("/usr/bin/mvn");

    @TempDir
    Path parent;

    @Test
    void aPassingRunReportsPassedSourcesAreWrittenAndTheWorkspaceIsRemoved() throws IOException {
        AtomicReference<Path> workspace = new AtomicReference<>();
        ProcessStarter starter = builder -> {
            workspace.set(builder.directory().toPath());
            assertThat(builder.directory().toPath().resolve("pom.xml")).exists();
            assertThat(builder.directory().toPath().resolve("src/test/java/com/testforge/automation/LoginPage.java"))
                    .hasContent(PAGE);
            assertThat(builder.directory().toPath().resolve("src/test/java/com/testforge/automation/LoginTest.java"))
                    .hasContent(TEST);
            writeReport(builder.directory().toPath(), passingXml());
            return FakeProcess.finishedWith("BUILD SUCCESS", 0);
        };

        TestRunResult result = runner(starter, Map.of("PATH", "/usr/bin")).run(set(), URL);

        assertThat(result.outcome()).isEqualTo(RunOutcome.PASSED);
        assertThat(result.tests()).containsExactly(
                new TestCaseResult("com.testforge.automation.LoginTest", "signsIn", TestStatus.PASS, ""));
        assertThat(result.workspaceRemoved()).isTrue();
        assertThat(workspace.get()).doesNotExist();
        assertThat(result.durationMs()).isGreaterThanOrEqualTo(0L);
    }

    @Test
    void theCommandIsAnArgumentListWithTheProfileAndTheBaseUrlAndNoShell() {
        AtomicReference<List<String>> command = new AtomicReference<>();
        ProcessStarter starter = builder -> {
            command.set(List.copyOf(builder.command()));
            writeReport(builder.directory().toPath(), passingXml());
            return FakeProcess.finishedWith("", 0);
        };

        runner(starter, Map.of("PATH", "/usr/bin")).run(set(), URL);

        assertThat(command.get()).containsExactly(MVN.toString(), "-B", "-ntp", "-Pjunit5", "test",
                "-Dtestforge.baseUrl=" + URL);
        assertThat(command.get()).noneMatch(part -> part.equals("sh") || part.equals("bash"));
    }

    @Test
    void theChildEnvironmentHoldsOnlyTheAllowlistAndNeverTheApiKey() {
        Map<String, String> parentEnv = Map.of(
                "PATH", "/usr/bin",
                "HOME", "/home/tester",
                "LANG", "en_US.UTF-8",
                "OPENROUTER_API_KEY", "sk-live-should-never-reach-the-child",
                "SECRET_TOKEN", "also-secret",
                "AWS_SECRET_ACCESS_KEY", "more-secret");
        AtomicReference<Map<String, String>> childEnv = new AtomicReference<>();
        ProcessStarter starter = builder -> {
            childEnv.set(Map.copyOf(builder.environment()));
            writeReport(builder.directory().toPath(), passingXml());
            return FakeProcess.finishedWith("", 0);
        };

        runner(starter, parentEnv).run(set(), URL);

        assertThat(childEnv.get()).containsOnlyKeys("PATH", "HOME", "LANG");
        assertThat(childEnv.get().keySet()).isSubsetOf(TestRunner.ENV_ALLOWLIST);
        assertThat(childEnv.get().values()).noneMatch(v -> v.contains("sk-live"));
    }

    @Test
    void failedAndErroredTestsReportFailedWithPerTestStatuses() {
        ProcessStarter starter = builder -> {
            writeReport(builder.directory().toPath(), mixedXml());
            return FakeProcess.finishedWith("Tests run: 4", 1);
        };

        TestRunResult result = runner(starter, Map.of("PATH", "/usr/bin")).run(set(), URL);

        assertThat(result.outcome()).isEqualTo(RunOutcome.FAILED);
        assertThat(result.tests()).extracting(TestCaseResult::status)
                .containsExactly(TestStatus.PASS, TestStatus.FAIL, TestStatus.ERROR, TestStatus.SKIPPED);
        assertThat(result.tests().get(1).message()).isEqualTo("expected dashboard");
    }

    @Test
    void aCompileErrorIsReportedAsErrorNotAsAFailedTest() {
        ProcessStarter starter = builder -> FakeProcess.finishedWith(
                "[ERROR] COMPILATION ERROR : cannot find symbol", 1);

        TestRunResult result = runner(starter, Map.of("PATH", "/usr/bin")).run(set(), URL);

        assertThat(result.outcome()).isEqualTo(RunOutcome.ERROR);
        assertThat(result.reason()).contains("did not compile");
    }

    @Test
    void aMissingMavenIsToolchainMissingAndNoProcessStarts() {
        AtomicBoolean started = new AtomicBoolean(false);
        ProcessStarter starter = builder -> {
            started.set(true);
            return FakeProcess.finishedWith("", 0);
        };
        TestRunner runner = new TestRunner(props(Duration.ofSeconds(120)), name -> Optional.empty(), starter,
                Map.of("PATH", "/usr/bin"), parent);

        TestRunResult result = runner.run(set(), URL);

        assertThat(result.outcome()).isEqualTo(RunOutcome.TOOLCHAIN_MISSING);
        assertThat(result.reason()).contains("mvn");
        assertThat(started.get()).isFalse();
    }

    @Test
    void aProcessPastTheTimeoutIsKilledWithItsDescendants() {
        ProcessHandle child = mock(ProcessHandle.class);
        when(child.destroyForcibly()).thenReturn(true);
        FakeProcess stuck = new FakeProcess("", 0, false, List.of(child));
        ProcessStarter starter = builder -> stuck;
        TestRunner runner = new TestRunner(props(Duration.ofMillis(50)), toolchain(), starter,
                Map.of("PATH", "/usr/bin"), parent);

        TestRunResult result = runner.run(set(), URL);

        assertThat(result.outcome()).isEqualTo(RunOutcome.TIMED_OUT);
        assertThat(result.reason()).contains("stopped");
        verify(child).destroyForcibly();
        assertThat(stuck.wasDestroyed()).isTrue();
        assertThat(result.workspaceRemoved()).isTrue();
    }

    @Test
    void outputIsCappedAtTheConfiguredLimitIncludingTheNotice() {
        String huge = "a".repeat(250_000);
        ProcessStarter starter = builder -> FakeProcess.finishedWith(huge, 1);
        TestRunner runner = new TestRunner(new RunnerProperties(Duration.ofSeconds(120), 200_000),
                toolchain(), starter, Map.of("PATH", "/usr/bin"), parent);

        TestRunResult result = runner.run(set(), URL);

        assertThat(result.output().length()).isLessThanOrEqualTo(200_000);
        assertThat(result.output()).contains("truncated");
    }

    @Test
    void surefireReportsMapToStatusesAndSkipAMalformedFile(@TempDir Path reports) throws IOException {
        Files.writeString(reports.resolve("TEST-LoginTest.xml"), mixedXml(), StandardCharsets.UTF_8);
        Files.writeString(reports.resolve("TEST-Broken.xml"), "<testsuite><testcase", StandardCharsets.UTF_8);

        List<TestCaseResult> cases = TestRunner.parseSurefireReports(reports);

        assertThat(cases).extracting(TestCaseResult::status)
                .containsExactly(TestStatus.PASS, TestStatus.FAIL, TestStatus.ERROR, TestStatus.SKIPPED);
    }

    private TestRunner runner(ProcessStarter starter, Map<String, String> env) {
        return new TestRunner(props(Duration.ofSeconds(120)), toolchain(), starter, env, parent);
    }

    private static RunnerProperties props(Duration timeout) {
        return new RunnerProperties(timeout, 200_000);
    }

    private static TestRunner.Toolchain toolchain() {
        return name -> name.equals("mvn") || name.equals("java") ? Optional.of(MVN) : Optional.empty();
    }

    private static GeneratedTestSet set() {
        return new GeneratedTestSet("Login", TestFramework.JUNIT5, PKG, PAGE, TEST);
    }

    private static void writeReport(Path workspace, String xml) {
        try {
            Path dir = Files.createDirectories(workspace.resolve("target/surefire-reports"));
            Files.writeString(dir.resolve("TEST-com.testforge.automation.LoginTest.xml"), xml, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String passingXml() {
        return """
                <testsuite name="com.testforge.automation.LoginTest" tests="1">
                  <testcase classname="com.testforge.automation.LoginTest" name="signsIn" time="0.2"/>
                </testsuite>
                """;
    }

    private static String mixedXml() {
        return """
                <testsuite name="com.testforge.automation.LoginTest" tests="4">
                  <testcase classname="com.testforge.automation.LoginTest" name="passes" time="0.1"/>
                  <testcase classname="com.testforge.automation.LoginTest" name="fails">
                    <failure message="expected dashboard">stack trace</failure>
                  </testcase>
                  <testcase classname="com.testforge.automation.LoginTest" name="errors">
                    <error message="NullPointerException"/>
                  </testcase>
                  <testcase classname="com.testforge.automation.LoginTest" name="skipped">
                    <skipped/>
                  </testcase>
                </testsuite>
                """;
    }
}
