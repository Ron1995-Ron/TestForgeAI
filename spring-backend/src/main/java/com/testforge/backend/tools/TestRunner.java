package com.testforge.backend.tools;

import com.testforge.backend.config.RunnerProperties;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * Runs generated tests with Maven. This is the Java port of {@code services/test_runner.py} and follows the
 * same controls (B-053, FR-026 to FR-028, FR-030, C-27, C-35):
 * <ul>
 *   <li>A new temporary workspace holds the runner POM and the two sources. It is removed in {@code finally}.</li>
 *   <li>Maven starts from an argument list with no shell.</li>
 *   <li>The child environment holds only {@link #ENV_ALLOWLIST}. The API key is never passed.</li>
 *   <li>A run past the timeout is killed with its descendants. The kill cannot be skipped.</li>
 *   <li>Output is capped, and the cap includes the truncation notice.</li>
 *   <li>A missing {@code java} or {@code mvn} gives TOOLCHAIN_MISSING, not a test failure.</li>
 * </ul>
 * Run controls mirror the Python runner. One difference: Java cannot put a child in its own process group, so
 * the kill targets the child's descendant handles, collected before the parent is killed.
 */
public class TestRunner {

    private static final Logger log = LoggerFactory.getLogger(TestRunner.class);

    /** Outcomes in data-model.md: TestRun.outcome. */
    public enum RunOutcome { PASSED, FAILED, ERROR, TIMED_OUT, TOOLCHAIN_MISSING }

    /** Statuses in contracts/backend-api.yaml: TestRun.tests[].status. */
    public enum TestStatus { PASS, FAIL, ERROR, SKIPPED }

    /** One test case from a Surefire report. The message is capped at 2000 characters. */
    public record TestCaseResult(String className, String name, TestStatus status, String message) {
    }

    /** The result of one run (data-model.md: TestRun). */
    public record TestRunResult(
            RunOutcome outcome,
            List<TestCaseResult> tests,
            String output,
            long durationMs,
            boolean workspaceRemoved,
            String reason) {

        TestRunResult withWorkspaceRemoved(boolean removed) {
            return new TestRunResult(outcome, tests, output, durationMs, removed, reason);
        }
    }

    /** Starts a child process. Tests replace it with a stub that writes reports and never runs Maven. */
    public interface ProcessStarter {
        Process start(ProcessBuilder builder) throws IOException;
    }

    /** Finds an executable. The production version searches the backend's PATH. */
    public interface Toolchain {
        Optional<Path> locate(String executable);
    }

    /** The only environment variables the child process may receive (B-053, C-27). */
    public static final Set<String> ENV_ALLOWLIST = Set.of(
            "PATH", "HOME", "JAVA_HOME", "TMPDIR", "PLAYWRIGHT_BROWSERS_PATH",
            "LANG", "LC_ALL", "TEMP", "TMP", "SYSTEMROOT");

    static final String TEMPLATE_RESOURCE = "/runner-template/pom.xml";
    static final String BASE_URL_PROPERTY = "testforge.baseUrl";
    static final String COMPILE_FAILURE_MARKER = "COMPILATION ERROR";
    static final int MAX_MESSAGE_CHARS = 2000;
    static final String WORKSPACE_PREFIX = "testforge-run-";
    private static final Duration KILL_WAIT = Duration.ofSeconds(10);
    private static final Duration READER_JOIN = Duration.ofSeconds(5);

    private final RunnerProperties properties;
    private final Toolchain toolchain;
    private final ProcessStarter starter;
    private final Map<String, String> parentEnv;
    private final Path workspaceParent;

    /** D-4 and C-35: the demo-use exception. Logged once at startup, and in the README. */
    static final String DEMO_USE_NOTICE = "DEMO USE ONLY (D-4, C-35): generated test code runs with this operator's OS "
            + "privileges and unrestricted network and file access. Shared deployment is not permitted without a "
            + "container sandbox.";

    @Autowired
    public TestRunner(RunnerProperties properties) {
        this(properties, pathToolchain(System.getenv()), builder -> builder.start(), System.getenv(),
                Path.of(System.getProperty("java.io.tmpdir")));
        log.warn(DEMO_USE_NOTICE);
    }

    TestRunner(RunnerProperties properties, Toolchain toolchain, ProcessStarter starter,
            Map<String, String> parentEnv, Path workspaceParent) {
        this.properties = properties;
        this.toolchain = toolchain;
        this.starter = starter;
        this.parentEnv = Map.copyOf(parentEnv);
        this.workspaceParent = workspaceParent;
    }

    /** Runs the generated sources against {@code targetUrl}. Never throws for run failures. */
    public TestRunResult run(GeneratedTestSet set, String targetUrl) {
        long started = System.nanoTime();
        Optional<Path> mvn = toolchain.locate("mvn");
        Optional<Path> java = toolchain.locate("java");
        List<String> missing = new ArrayList<>();
        if (mvn.isEmpty()) {
            missing.add("mvn");
        }
        if (java.isEmpty()) {
            missing.add("java");
        }
        if (!missing.isEmpty()) {
            return new TestRunResult(RunOutcome.TOOLCHAIN_MISSING, List.of(), "", elapsedMs(started), true,
                    "Not found on the PATH: " + String.join(", ", missing)
                            + ". Install JDK 21 and Maven 3.9 or later, then restart the backend.");
        }

        Path workspace = null;
        TestRunResult result = null;
        boolean removed = true;
        try {
            workspace = Files.createTempDirectory(workspaceParent, WORKSPACE_PREFIX);
            populateWorkspace(workspace, set);
            result = execute(workspace, mvn.get(), set, targetUrl, started);
        } catch (IOException e) {
            log.warn("test run could not start errorType={}", e.getClass().getSimpleName());
            result = new TestRunResult(RunOutcome.ERROR, List.of(), "", elapsedMs(started), true,
                    "The generated tests could not be prepared or started.");
        } finally {
            if (workspace != null) {
                removed = deleteRecursively(workspace);
            }
        }
        return result.withWorkspaceRemoved(removed);
    }

    private TestRunResult execute(Path workspace, Path mvn, GeneratedTestSet set, String targetUrl, long started)
            throws IOException {
        List<String> command = List.of(
                mvn.toString(), "-B", "-ntp", "-P" + set.framework().mavenProfile(), "test",
                "-D" + BASE_URL_PROPERTY + "=" + targetUrl);
        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(workspace.toFile())
                .redirectErrorStream(true);
        builder.environment().clear();
        for (String key : ENV_ALLOWLIST) {
            String value = parentEnv.get(key);
            if (value != null) {
                builder.environment().put(key, value);
            }
        }

        Process process = starter.start(builder);
        CappedOutput output = new CappedOutput(properties.maxOutputChars());
        Thread reader = new Thread(() -> pump(process.getInputStream(), output), "test-run-output");
        reader.setDaemon(true);
        reader.start();

        boolean finished;
        try {
            finished = process.waitFor(properties.timeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            killTree(process);
            throw new IOException("interrupted while the tests ran", e);
        }
        if (!finished) {
            killTree(process);
            joinReader(reader);
            log.info("test run stopped at the timeout");
            return new TestRunResult(RunOutcome.TIMED_OUT, List.of(), output.render(), elapsedMs(started), true,
                    "The run was stopped after " + properties.timeout().toSeconds() + " seconds.");
        }
        joinReader(reader);

        String text = output.render();
        List<TestCaseResult> cases = parseSurefireReports(workspace.resolve("target/surefire-reports"));
        long failed = cases.stream().filter(c -> c.status() == TestStatus.FAIL || c.status() == TestStatus.ERROR).count();
        int exit = process.exitValue();
        RunOutcome outcome;
        String reason;
        if (exit == 0) {
            outcome = RunOutcome.PASSED;
            reason = "";
        } else if (failed > 0) {
            outcome = RunOutcome.FAILED;
            reason = failed + " of " + cases.size() + " tests failed or errored.";
        } else if (cases.isEmpty() && text.contains(COMPILE_FAILURE_MARKER)) {
            outcome = RunOutcome.ERROR;
            reason = "The generated code did not compile. See the log for the compiler output.";
        } else {
            outcome = RunOutcome.ERROR;
            reason = "Maven stopped before the tests ran.";
        }
        log.info("test run finished outcome={} tests={}", outcome, cases.size());
        return new TestRunResult(outcome, cases, text, elapsedMs(started), false, reason);
    }

    /** Fills a new workspace: the runner POM, then the two sources under src/test/java/<package path>. */
    static void populateWorkspace(Path workspace, GeneratedTestSet set) throws IOException {
        try (InputStream template = TestRunner.class.getResourceAsStream(TEMPLATE_RESOURCE)) {
            if (template == null) {
                throw new IOException("runner template is missing from the classpath");
            }
            Files.copy(template, workspace.resolve("pom.xml"));
        }
        Path sourceDir = workspace.resolve("src/test/java").resolve(set.javaPackage().replace('.', '/'))
                .normalize();
        if (!sourceDir.startsWith(workspace)) {
            throw new IOException("generated sources would be written outside the workspace");
        }
        Files.createDirectories(sourceDir);
        Files.writeString(sourceDir.resolve(set.featureName() + "Page.java"), set.pageSource(), StandardCharsets.UTF_8);
        Files.writeString(sourceDir.resolve(set.featureName() + "Test.java"), set.testSource(), StandardCharsets.UTF_8);
    }

    /** Kills the whole tree. Descendants are collected first, because they are orphaned once the parent dies. */
    private static void killTree(Process process) {
        try {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
        } catch (RuntimeException e) {
            log.debug("could not enumerate descendants errorType={}", e.getClass().getSimpleName());
        }
        process.destroyForcibly();
        try {
            process.waitFor(KILL_WAIT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void joinReader(Thread reader) {
        try {
            reader.join(READER_JOIN.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void pump(InputStream stream, CappedOutput output) {
        try (stream) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = stream.read(buffer)) != -1) {
                output.append(new String(buffer, 0, read, StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            output.append("\n[output stream closed: " + e.getClass().getSimpleName() + "]");
        }
    }

    /** Deletes the workspace. Returns true when nothing is left. Never throws. */
    static boolean deleteRecursively(Path workspace) {
        try (Stream<Path> paths = Files.walk(workspace)) {
            paths.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            });
            return !Files.exists(workspace);
        } catch (IOException | RuntimeException e) {
            log.warn("workspace cleanup failed errorType={}", e.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * Maps each testcase in the Surefire XML reports to a status. A failure element gives FAIL, an error gives
     * ERROR, a skipped element gives SKIPPED, and anything else is PASS. A report that is not well-formed XML is
     * skipped. XML is parsed with DOCTYPE and external entities disabled.
     */
    static List<TestCaseResult> parseSurefireReports(Path reportsDir) {
        if (!Files.isDirectory(reportsDir)) {
            return List.of();
        }
        List<TestCaseResult> results = new ArrayList<>();
        try (Stream<Path> files = Files.list(reportsDir)) {
            for (Path file : files.filter(TestRunner::isSurefireReport).sorted().toList()) {
                org.w3c.dom.Document document;
                try {
                    document = secureBuilder().parse(file.toFile());
                } catch (SAXException | IOException | javax.xml.parsers.ParserConfigurationException e) {
                    log.debug("skipped a malformed surefire report errorType={}", e.getClass().getSimpleName());
                    continue;
                }
                NodeList cases = document.getElementsByTagName("testcase");
                for (int i = 0; i < cases.getLength(); i++) {
                    results.add(toResult((Element) cases.item(i)));
                }
            }
        } catch (IOException e) {
            return List.of();
        }
        return results;
    }

    private static TestCaseResult toResult(Element testcase) {
        TestStatus status = TestStatus.PASS;
        String message = "";
        for (Node child = testcase.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (!(child instanceof Element element)) {
                continue;
            }
            TestStatus mapped = switch (element.getTagName()) {
                case "failure" -> TestStatus.FAIL;
                case "error" -> TestStatus.ERROR;
                case "skipped" -> TestStatus.SKIPPED;
                default -> null;
            };
            if (mapped != null) {
                status = mapped;
                String attribute = element.getAttribute("message");
                message = attribute.isEmpty() ? element.getTextContent().trim() : attribute;
                break;
            }
        }
        String capped = message.length() > MAX_MESSAGE_CHARS ? message.substring(0, MAX_MESSAGE_CHARS) : message;
        return new TestCaseResult(testcase.getAttribute("classname"), testcase.getAttribute("name"), status, capped);
    }

    private static boolean isSurefireReport(Path path) {
        String name = path.getFileName().toString();
        return name.startsWith("TEST-") && name.endsWith(".xml");
    }

    private static DocumentBuilder secureBuilder() throws javax.xml.parsers.ParserConfigurationException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder();
    }

    /** The PATH search used in production. It is the backend's own PATH, not the child's. */
    static Toolchain pathToolchain(Map<String, String> environment) {
        return executable -> {
            for (String dir : environment.getOrDefault("PATH", "").split(File.pathSeparator)) {
                if (dir.isBlank()) {
                    continue;
                }
                Path candidate = Path.of(dir, executable);
                if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) {
                    return Optional.of(candidate);
                }
            }
            return Optional.empty();
        };
    }

    static String capTail(String text, int maxChars) {
        if (text.length() <= maxChars) {
            return text;
        }
        String notice = "[log truncated: showing the last characters]\n";
        int keep = Math.max(0, maxChars - notice.length());
        return notice + text.substring(text.length() - keep);
    }

    private static long elapsedMs(long startedNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
    }

    /** Keeps the tail of the output in bounded memory. Only the reader thread appends. */
    static final class CappedOutput {
        private final int maxChars;
        private final StringBuilder buffer = new StringBuilder();
        private boolean dropped;

        CappedOutput(int maxChars) {
            this.maxChars = maxChars;
        }

        synchronized void append(String chunk) {
            buffer.append(chunk);
            if (buffer.length() > maxChars * 2L) {
                buffer.delete(0, buffer.length() - maxChars);
                dropped = true;
            }
        }

        synchronized String render() {
            if (!dropped && buffer.length() <= maxChars) {
                return buffer.toString();
            }
            return capTail(buffer.toString(), maxChars);
        }
    }
}
