"""Compile and run generated Java Playwright suites (Revision 7, FR-3.7, FR-5, C-27).

Only this module starts a process for generated code (C-27). It makes no OpenRouter call
and reads no API key. The Streamlit UI calls run_generated_suite(), and never touches the
workspace or the subprocess directly.

Covers: FR-3.7, FR-5.1 to FR-5.9, C-07, C-20, C-23, C-27.
"""

from __future__ import annotations

import os
import queue
import re
import shutil
import signal
import subprocess
import tempfile
import threading
import time
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from enum import Enum
from pathlib import Path
from typing import Callable, Literal
from urllib.parse import urlsplit

from prompts.test_prompts import TEST_BASE_URL_PROPERTY, Framework
from services.llm_client import validate_java_package
from utils.exporter import java_files

# --------------------------------------------------------------------------- #
# Constants (plan §3)
# --------------------------------------------------------------------------- #

RUN_TIMEOUT_SECONDS: float = 120.0
RUN_LOG_MAX_CHARS: int = 200_000
RUN_ENV_ALLOWLIST: tuple[str, ...] = (
    "PATH", "HOME", "LANG", "LC_ALL", "TMPDIR", "JAVA_HOME", "MAVEN_OPTS", "PLAYWRIGHT_BROWSERS_PATH",
    "SYSTEMROOT", "SYSTEMDRIVE", "USERPROFILE", "TEMP", "TMP", "PATHEXT", "COMSPEC",
)

TEMPLATE_POM = Path(__file__).resolve().parent.parent / "java_runner" / "pom.xml"
SUREFIRE_REPORTS_DIR = Path("target") / "surefire-reports"

_PROFILE_BY_FRAMEWORK: dict[str, str] = {"JUnit 5": "junit5", "TestNG": "testng"}
_COMPILE_FAILURE_MARKER = "COMPILATION ERROR"
_MAX_MESSAGE_CHARS = 2000
_POLL_SECONDS = 0.2
_KILL_WAIT_SECONDS = 10.0
_READER_JOIN_SECONDS = 5.0
_PACKAGE_LINE = re.compile(r"^[ \t]*package[ \t]+([\w.]+)[ \t]*;[ \t\r]*$", re.MULTILINE)

# --------------------------------------------------------------------------- #
# Types (plan §4.5)
# --------------------------------------------------------------------------- #


class RunStatus(str, Enum):
    PASSED = "PASSED"
    FAILED = "FAILED"
    BUILD_ERROR = "BUILD_ERROR"
    TIMEOUT = "TIMEOUT"
    TOOLCHAIN_MISSING = "TOOLCHAIN_MISSING"
    ERROR = "ERROR"


@dataclass(frozen=True)
class TestCaseResult:
    class_name: str
    name: str
    status: Literal["PASS", "FAIL", "ERROR", "SKIPPED"]
    message: str


@dataclass(frozen=True)
class RunResult:
    status: RunStatus
    framework: Framework
    test_cases: tuple[TestCaseResult, ...]
    log: str
    reason: str


# --------------------------------------------------------------------------- #
# Validation and toolchain
# --------------------------------------------------------------------------- #


def validate_target_url(url: str) -> str:
    """Strip the URL. Require http or https, a host, and no whitespace (FR-5.1, AC-18).
    Return the stripped URL or raise ValueError."""
    candidate = (url or "").strip()
    if not candidate:
        raise ValueError("Enter a target URL, for example http://localhost:8080.")
    if any(ch.isspace() for ch in candidate):
        raise ValueError("The target URL must not contain spaces.")
    try:
        parts = urlsplit(candidate)
        parts.port  # raises ValueError for a malformed port
    except ValueError as exc:
        raise ValueError("The target URL is not valid.") from exc
    if parts.scheme not in ("http", "https") or not parts.hostname:
        raise ValueError("The target URL must start with http:// or https:// and include a host.")
    return candidate


def missing_toolchain(mvn_executable: str | None = None) -> list[str]:
    """Return the names among 'java' and 'mvn' that cannot be found on the PATH (AC-24).
    mvn_executable, when given, replaces the 'mvn' lookup (used by the stubbed tests)."""
    missing: list[str] = []
    if shutil.which("java") is None:
        missing.append("java")
    if shutil.which(mvn_executable or "mvn") is None:
        missing.append("mvn")
    return missing


# --------------------------------------------------------------------------- #
# Workspace (FR-5.3, FR-5.9)
# --------------------------------------------------------------------------- #


def build_workspace(
    *,
    feature_name: str,
    page_class_code: str,
    test_class_code: str,
    java_package: str,
    parent_dir: Path,
) -> Path:
    """Create a new workspace directory under parent_dir and return its path (FR-5.3, AC-19).

    Copies java_runner/pom.xml and writes the two sources from utils.exporter.java_files
    (the same bytes as the downloads) to src/test/java/<package path>/. Each source must
    declare exactly one package line equal to java_package, or ValueError is raised.
    The validator has already corrected that line, so this is a guard.
    """
    package = validate_java_package(java_package)
    for label, source in (("Page", page_class_code), ("Test", test_class_code)):
        declared = _PACKAGE_LINE.findall(source)
        if declared != [package]:
            raise ValueError(
                f"The {label} class must declare exactly one package line: package {package};"
            )
    files = java_files(feature_name, page_class_code, test_class_code)  # validates PascalCase

    workspace = Path(tempfile.mkdtemp(prefix="testforge-run-", dir=parent_dir))
    shutil.copyfile(TEMPLATE_POM, workspace / "pom.xml")
    source_dir = workspace.joinpath("src", "test", "java", *package.split("."))
    source_dir.mkdir(parents=True)
    for file_name, data in files:
        (source_dir / file_name).write_bytes(data)
    return workspace


# --------------------------------------------------------------------------- #
# Surefire parsing (FR-5.6)
# --------------------------------------------------------------------------- #


def parse_surefire_reports(reports_dir: Path) -> tuple[TestCaseResult, ...]:
    """Map every <testcase> in the TEST-*.xml files to a TestCaseResult.

    <failure> -> FAIL, <error> -> ERROR, <skipped> -> SKIPPED, otherwise PASS. The message
    is the element's message attribute, or its text when the attribute is empty. A report
    that is not well-formed XML is skipped. The console log still shows it.
    """
    if not reports_dir.is_dir():
        return ()
    results: list[TestCaseResult] = []
    for report in sorted(reports_dir.glob("TEST-*.xml")):
        try:
            root = ET.parse(report).getroot()
        except ET.ParseError:
            continue
        for case in root.iter("testcase"):
            status: Literal["PASS", "FAIL", "ERROR", "SKIPPED"] = "PASS"
            message = ""
            for tag, mapped in (("failure", "FAIL"), ("error", "ERROR"), ("skipped", "SKIPPED")):
                element = case.find(tag)
                if element is not None:
                    status = mapped  # type: ignore[assignment]
                    message = element.get("message") or (element.text or "").strip()
                    break
            results.append(
                TestCaseResult(
                    class_name=case.get("classname", ""),
                    name=case.get("name", ""),
                    status=status,
                    message=message[:_MAX_MESSAGE_CHARS],
                )
            )
    return tuple(results)


# --------------------------------------------------------------------------- #
# Process execution (FR-5.4, FR-5.5, FR-5.9, C-27)
# --------------------------------------------------------------------------- #


def _pump(stream_name: str, pipe, events: queue.Queue) -> None:
    """Reader thread. It only enqueues lines and never touches Streamlit (plan §4.5).
    A None line marks the end of this stream."""
    try:
        for raw in iter(pipe.readline, b""):
            events.put((stream_name, raw.decode("utf-8", errors="replace").rstrip("\r\n")))
    finally:
        pipe.close()
        events.put((stream_name, None))


def _kill_process_group(proc: subprocess.Popen) -> None:
    """Kill the whole process tree, so Maven's child JVM dies with it (AC-22)."""
    if os.name == "nt":
        subprocess.run(
            ["taskkill", "/F", "/T", "/PID", str(proc.pid)],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=False,
        )
    else:
        try:
            os.killpg(proc.pid, signal.SIGKILL)  # the group id equals the pid (start_new_session)
        except ProcessLookupError:
            pass
    try:
        proc.wait(timeout=_KILL_WAIT_SECONDS)
    except subprocess.TimeoutExpired:
        pass


def _popen_kwargs() -> dict:
    if os.name == "nt":
        return {"creationflags": subprocess.CREATE_NEW_PROCESS_GROUP}  # type: ignore[attr-defined]
    return {"start_new_session": True}


def _truncate_log(text: str) -> str:
    if len(text) <= RUN_LOG_MAX_CHARS:
        return text
    return (
        f"[log truncated: showing the last {RUN_LOG_MAX_CHARS} characters]\n"
        + text[-RUN_LOG_MAX_CHARS:]
    )


def run_suite(
    workspace: Path,
    *,
    framework: Framework,
    target_url: str,
    timeout_s: float = RUN_TIMEOUT_SECONDS,
    on_output: Callable[[Literal["stdout", "stderr"], str], None] | None = None,
    mvn_executable: str | None = None,
) -> RunResult:
    """Run the suite in an existing workspace and return its structured result (FR-5.4 to FR-5.7).

    Command (argument list, no shell):
        mvn -B -ntp -P<junit5|testng> test -Dtestforge.baseUrl=<url>
    Output is read by reader threads. The calling thread takes each line from a queue and
    calls on_output, so the UI updates on the script thread (AC-23). stderr lines are
    prefixed with "[stderr] " in the stored log.
    The child environment holds only the RUN_ENV_ALLOWLIST variables that are set (C-27, AC-25).
    On timeout, or if this function is interrupted, the process group is killed (AC-22).
    """
    url = validate_target_url(target_url)
    if framework not in _PROFILE_BY_FRAMEWORK:
        raise ValueError(f"Unknown framework: {framework!r}")
    profile = _PROFILE_BY_FRAMEWORK[framework]

    missing = missing_toolchain(mvn_executable)
    if missing:
        return RunResult(
            status=RunStatus.TOOLCHAIN_MISSING,
            framework=framework,
            test_cases=(),
            log="",
            reason=(
                f"Not found on the PATH: {', '.join(missing)}. "
                "Install JDK 21 and Maven 3.9 or later, then restart the app."
            ),
        )
    mvn = mvn_executable or shutil.which("mvn")
    command = [
        mvn, "-B", "-ntp", f"-P{profile}", "test",
        f"-D{TEST_BASE_URL_PROPERTY}={url}",
    ]
    env = {key: os.environ[key] for key in RUN_ENV_ALLOWLIST if key in os.environ}

    proc = subprocess.Popen(
        command,
        cwd=workspace,
        env=env,
        stdin=subprocess.DEVNULL,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        **_popen_kwargs(),
    )
    events: queue.Queue = queue.Queue()
    readers = [
        threading.Thread(target=_pump, args=("stdout", proc.stdout, events), daemon=True),
        threading.Thread(target=_pump, args=("stderr", proc.stderr, events), daemon=True),
    ]
    for reader in readers:
        reader.start()

    chunks: list[str] = []
    deadline = time.monotonic() + timeout_s
    timed_out = False
    finished_streams = 0
    completed_normally = False
    try:
        while finished_streams < 2 or proc.poll() is None:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                timed_out = True
                break
            try:
                stream_name, line = events.get(timeout=min(_POLL_SECONDS, remaining))
            except queue.Empty:
                continue
            if line is None:
                finished_streams += 1
                continue
            chunks.append(line if stream_name == "stdout" else f"[stderr] {line}")
            if on_output is not None:
                on_output(stream_name, line)  # type: ignore[arg-type]
        completed_normally = not timed_out
    finally:
        if not completed_normally:
            _kill_process_group(proc)
        for reader in readers:
            reader.join(timeout=_READER_JOIN_SECONDS)

    full_text = "\n".join(chunks)
    log = _truncate_log(full_text)

    if timed_out:
        return RunResult(
            status=RunStatus.TIMEOUT,
            framework=framework,
            test_cases=(),
            log=log,
            reason=f"The run was stopped after {timeout_s:g} seconds.",
        )

    cases = parse_surefire_reports(workspace / SUREFIRE_REPORTS_DIR)
    failed = [case for case in cases if case.status in ("FAIL", "ERROR")]
    if proc.returncode == 0:
        return RunResult(RunStatus.PASSED, framework, cases, log, "")
    if failed:
        return RunResult(
            RunStatus.FAILED, framework, cases, log,
            f"{len(failed)} of {len(cases)} tests failed or errored.",
        )
    if not cases and _COMPILE_FAILURE_MARKER in full_text:
        return RunResult(
            RunStatus.BUILD_ERROR, framework, (), log,
            "The generated code did not compile. See the log for the compiler output.",
        )
    return RunResult(
        RunStatus.ERROR, framework, cases, log,
        "Maven stopped before the tests ran. See the log.",
    )


def run_generated_suite(
    *,
    feature_name: str,
    page_class_code: str,
    test_class_code: str,
    java_package: str,
    framework: Framework,
    target_url: str,
    on_output: Callable[[Literal["stdout", "stderr"], str], None] | None = None,
    timeout_s: float = RUN_TIMEOUT_SECONDS,
    mvn_executable: str | None = None,
) -> RunResult:
    """Public entry point for the UI (FR-5.9). It validates the URL first, then creates a
    temporary directory, builds the workspace, runs the suite, and removes the directory on
    exit, including when an exception is raised."""
    validate_target_url(target_url)
    with tempfile.TemporaryDirectory(prefix="testforge-parent-") as parent:
        workspace = build_workspace(
            feature_name=feature_name,
            page_class_code=page_class_code,
            test_class_code=test_class_code,
            java_package=java_package,
            parent_dir=Path(parent),
        )
        return run_suite(
            workspace,
            framework=framework,
            target_url=target_url,
            timeout_s=timeout_s,
            on_output=on_output,
            mvn_executable=mvn_executable,
        )
