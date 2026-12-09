"""T007 checks for services/test_runner.py. Offline: no Maven, no network, no API key.

Every test that starts a process uses a shell stub in place of `mvn`, passed as
mvn_executable. The stub records its arguments, its environment, and its timing, and
writes Surefire-style XML reports where a test needs them.
"""

import os
import shutil
import tempfile
import threading
import time
import unittest
from pathlib import Path
from unittest import mock

from services import test_runner as tr
from utils import exporter

PAGE_SRC = (
    "package com.testforge.automation;\n\n"
    "import com.microsoft.playwright.*;\n\n"
    "public class LoginPage {\n    // locators\n}\n"
)
TEST_SRC = (
    "package com.testforge.automation;\n\n"
    "import com.microsoft.playwright.*;\n"
    "import org.junit.jupiter.api.Test;\n\n"
    "public class LoginTest {\n    @Test void loginWorks() {}\n}\n"
)
PACKAGE = "com.testforge.automation"
POSIX_ONLY = unittest.skipIf(os.name == "nt", "stub mvn is a POSIX shell script")


def _write_stub(directory: Path, body: str) -> str:
    path = directory / "mvn-stub.sh"
    path.write_text("#!/bin/sh\n" + body, encoding="utf-8")
    path.chmod(0o755)
    return str(path)


def _report_block(testcases_xml: str) -> str:
    """Shell lines that write one Surefire report, as the real plugin would."""
    return (
        "mkdir -p target/surefire-reports\n"
        "cat > target/surefire-reports/TEST-com.testforge.automation.LoginTest.xml <<'XML'\n"
        '<?xml version="1.0" encoding="UTF-8"?>\n'
        '<testsuite name="com.testforge.automation.LoginTest" tests="3">\n'
        f"{testcases_xml}\n"
        "</testsuite>\n"
        "XML\n"
    )


class ValidateTargetUrlTests(unittest.TestCase):
    def test_accepts_http_and_https_with_host(self):
        self.assertEqual(tr.validate_target_url(" http://localhost:8080 "), "http://localhost:8080")
        self.assertEqual(tr.validate_target_url("https://example.com/app"), "https://example.com/app")

    def test_rejects_blank_and_wrong_scheme_and_missing_host(self):
        for bad in ("", "   ", "ftp://example.com", "example.com", "http://", "https:///path"):
            with self.subTest(url=bad), self.assertRaises(ValueError):
                tr.validate_target_url(bad)

    def test_rejects_spaces_and_bad_port(self):
        with self.assertRaises(ValueError):
            tr.validate_target_url("http://exa mple.com")
        with self.assertRaises(ValueError):
            tr.validate_target_url("http://localhost:99999x")


class BuildWorkspaceTests(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.parent = Path(self._tmp.name)

    def tearDown(self):
        self._tmp.cleanup()

    def _build(self, **overrides):
        args = dict(
            feature_name="Login", page_class_code=PAGE_SRC, test_class_code=TEST_SRC,
            java_package=PACKAGE, parent_dir=self.parent,
        )
        args.update(overrides)
        return tr.build_workspace(**args)

    def test_writes_pom_and_both_sources_at_package_path(self):
        workspace = self._build()
        self.assertEqual(
            (workspace / "pom.xml").read_bytes(), tr.TEMPLATE_POM.read_bytes()
        )
        source_dir = workspace / "src" / "test" / "java" / "com" / "testforge" / "automation"
        self.assertEqual(
            sorted(p.name for p in source_dir.iterdir()), ["LoginPage.java", "LoginTest.java"]
        )

    def test_source_bytes_equal_the_individual_downloads(self):  # AC-19, FR-5.3
        workspace = self._build()
        source_dir = workspace / "src" / "test" / "java" / "com" / "testforge" / "automation"
        for name, data in exporter.java_files("Login", PAGE_SRC, TEST_SRC):
            self.assertEqual((source_dir / name).read_bytes(), data)

    def test_each_workspace_is_a_new_directory(self):
        self.assertNotEqual(self._build(), self._build())

    def test_package_guard_rejects_mismatched_package_line(self):
        wrong = PAGE_SRC.replace("com.testforge.automation", "com.other")
        with self.assertRaises(ValueError):
            self._build(page_class_code=wrong)

    def test_package_guard_rejects_two_package_lines(self):
        doubled = PAGE_SRC + "\npackage com.testforge.automation;\n"
        with self.assertRaises(ValueError):
            self._build(page_class_code=doubled)

    def test_rejects_invalid_package_and_feature_name(self):
        with self.assertRaises(ValueError):
            self._build(java_package="Com.Bad")
        with self.assertRaises(ValueError):
            self._build(feature_name="login")
        self.assertEqual(list(self.parent.iterdir()), [])  # nothing created on failure


class ParseSurefireTests(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.reports = Path(self._tmp.name)

    def tearDown(self):
        self._tmp.cleanup()

    def test_maps_pass_fail_error_and_skipped(self):  # AC-20, AC-21
        (self.reports / "TEST-LoginTest.xml").write_text(
            '<testsuite>'
            '<testcase name="ok" classname="c.LoginTest" time="0.1"/>'
            '<testcase name="bad" classname="c.LoginTest"><failure message="expected Dashboard">x</failure></testcase>'
            '<testcase name="boom" classname="c.LoginTest"><error type="E">stack text</error></testcase>'
            '<testcase name="later" classname="c.LoginTest"><skipped/></testcase>'
            "</testsuite>",
            encoding="utf-8",
        )
        cases = {c.name: c for c in tr.parse_surefire_reports(self.reports)}
        self.assertEqual(cases["ok"].status, "PASS")
        self.assertEqual((cases["bad"].status, cases["bad"].message), ("FAIL", "expected Dashboard"))
        self.assertEqual((cases["boom"].status, cases["boom"].message), ("ERROR", "stack text"))
        self.assertEqual(cases["later"].status, "SKIPPED")

    def test_malformed_report_is_skipped_and_missing_dir_is_empty(self):
        (self.reports / "TEST-broken.xml").write_text("<testsuite><testcase", encoding="utf-8")
        self.assertEqual(tr.parse_surefire_reports(self.reports), ())
        self.assertEqual(tr.parse_surefire_reports(self.reports / "absent"), ())


@POSIX_ONLY
class RunSuiteStubTests(unittest.TestCase):
    """Every test here runs the stub through run_suite. Toolchain lookup is patched to
    'present', so the tests do not depend on a JDK being installed."""

    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.root = Path(self._tmp.name)
        self.parent = self.root / "parent"
        self.parent.mkdir()
        self.workspace = tr.build_workspace(
            feature_name="Login", page_class_code=PAGE_SRC, test_class_code=TEST_SRC,
            java_package=PACKAGE, parent_dir=self.parent,
        )
        patcher = mock.patch.object(tr, "missing_toolchain", return_value=[])
        patcher.start()
        self.addCleanup(patcher.stop)

    def tearDown(self):
        self._tmp.cleanup()

    def _run(self, body: str, **kwargs):
        stub = _write_stub(self.root, body)
        args = dict(framework="JUnit 5", target_url="http://localhost:8080",
                    mvn_executable=stub, timeout_s=20)
        args.update(kwargs)
        return tr.run_suite(self.workspace, **args)

    def test_passing_suite_reports_passed_and_pass_rows(self):  # AC-20
        body = _report_block(
            '<testcase name="loginWorks" classname="com.testforge.automation.LoginTest" time="0.4"/>'
        ) + 'echo "BUILD SUCCESS"\nexit 0\n'
        result = self._run(body)
        self.assertEqual(result.status, tr.RunStatus.PASSED)
        self.assertEqual(result.reason, "")
        self.assertEqual([(c.name, c.status) for c in result.test_cases], [("loginWorks", "PASS")])
        self.assertIn("BUILD SUCCESS", result.log)

    def test_failing_test_reports_failed_with_message(self):  # AC-21
        body = _report_block(
            '<testcase name="loginWorks" classname="com.testforge.automation.LoginTest">'
            '<failure message="Expected Dashboard but was Login">trace</failure></testcase>'
        ) + "exit 1\n"
        result = self._run(body)
        self.assertEqual(result.status, tr.RunStatus.FAILED)
        self.assertEqual(result.test_cases[0].status, "FAIL")
        self.assertEqual(result.test_cases[0].message, "Expected Dashboard but was Login")
        self.assertIn("1 of 1", result.reason)

    def test_compile_failure_is_build_error(self):  # AC-29
        body = 'echo "[ERROR] LoginTest.java: COMPILATION ERROR : cannot find symbol" \nexit 1\n'
        result = self._run(body)
        self.assertEqual(result.status, tr.RunStatus.BUILD_ERROR)
        self.assertIn("COMPILATION ERROR", result.log)
        self.assertEqual(result.test_cases, ())

    def test_other_failure_before_tests_is_error(self):
        result = self._run('echo "dependency resolution failed"\nexit 1\n')
        self.assertEqual(result.status, tr.RunStatus.ERROR)
        self.assertIn("dependency resolution failed", result.log)

    def test_arguments_select_profile_and_forward_base_url(self):  # FR-5.4, FR-3.7
        body = 'printf "%s\\n" "$@" > args.txt\nexit 0\n'
        self._run(body, framework="TestNG", target_url="https://shop.example.org")
        args = (self.workspace / "args.txt").read_text(encoding="utf-8").splitlines()
        self.assertIn("-Ptestng", args)
        self.assertIn("-Dtestforge.baseUrl=https://shop.example.org", args)
        self.assertIn("test", args)

    def test_junit_framework_selects_junit5_profile(self):
        self._run('printf "%s\\n" "$@" > args.txt\nexit 0\n', framework="JUnit 5")
        args = (self.workspace / "args.txt").read_text(encoding="utf-8").splitlines()
        self.assertIn("-Pjunit5", args)

    def test_output_streams_while_the_process_is_running(self):  # AC-23, FR-5.5
        body = (
            'echo "STARTED"\n'
            "sleep 2\n"
            'echo "warn-line" 1>&2\n'
            'echo "DONE"\n'
            "exit 0\n"
        )
        seen: list[tuple[float, str, str, int]] = []
        start = time.monotonic()
        main_thread = threading.get_ident()

        def on_output(stream, line):
            seen.append((time.monotonic() - start, stream, line, threading.get_ident()))

        result = self._run(body, on_output=on_output)
        self.assertEqual(result.status, tr.RunStatus.PASSED)

        started = [t for t, _, line, _ in seen if line == "STARTED"]
        self.assertTrue(started)
        self.assertLess(started[0], 1.5, "first line should arrive before the 2 s sleep ends")
        self.assertIn(("stderr", "warn-line"), [(s, l) for _, s, l, _ in seen])
        self.assertIn("[stderr] warn-line", result.log)
        # on_output must run on the calling thread, never on a reader thread (plan §4.5).
        self.assertTrue(all(thread == main_thread for *_, thread in seen))

    def test_environment_excludes_api_key_but_keeps_allowlist(self):  # AC-25, C-27
        secret = "sk-or-v1-test-secret-value-0123456789"
        with mock.patch.dict(os.environ, {"OPENROUTER_API_KEY": secret}):
            result = self._run("set\nexit 0\n")
        self.assertNotIn("OPENROUTER_API_KEY", result.log)
        self.assertNotIn(secret, result.log)
        self.assertIn("PATH=", result.log)

    def test_timeout_kills_the_process_tree(self):  # AC-22, FR-5.4
        pid_file = self.root / "child.pid"
        body = f'sleep 30 &\necho $! > "{pid_file}"\nwait\n'
        started = time.monotonic()
        result = self._run(body, timeout_s=1.0)
        self.assertLess(time.monotonic() - started, 15)
        self.assertEqual(result.status, tr.RunStatus.TIMEOUT)
        self.assertIn("1 seconds", result.reason)

        child = int(pid_file.read_text(encoding="utf-8").strip())
        for _ in range(50):
            try:
                os.kill(child, 0)
            except ProcessLookupError:
                break
            time.sleep(0.1)
        else:
            self.fail(f"child process {child} is still running after the timeout")

    def test_log_is_capped_and_keeps_the_tail(self):  # FR-5.5
        with mock.patch.object(tr, "RUN_LOG_MAX_CHARS", 100):
            result = self._run('printf "%0500d" 0\nexit 0\n')
        self.assertTrue(result.log.startswith("[log truncated"))
        self.assertLessEqual(len(result.log), 100 + 80)

    def test_invalid_url_is_refused_before_any_process_starts(self):  # AC-18
        marker = self.root / "started.txt"
        body = f'echo started > "{marker}"\nexit 0\n'
        with self.assertRaises(ValueError):
            self._run(body, target_url="ftp://example.com")
        self.assertFalse(marker.exists())

    def test_run_generated_suite_removes_its_workspace(self):  # FR-5.9
        stub = _write_stub(self.root, _report_block(
            '<testcase name="loginWorks" classname="com.testforge.automation.LoginTest"/>') + "exit 0\n")
        scratch = self.root / "tmp"
        scratch.mkdir()
        with mock.patch.object(tempfile, "tempdir", str(scratch)):
            result = tr.run_generated_suite(
                feature_name="Login", page_class_code=PAGE_SRC, test_class_code=TEST_SRC,
                java_package=PACKAGE, framework="JUnit 5",
                target_url="http://localhost:8080", mvn_executable=stub, timeout_s=20,
            )
        self.assertEqual(result.status, tr.RunStatus.PASSED)
        self.assertEqual(list(scratch.iterdir()), [], "temporary workspace was not removed")

    def test_run_generated_suite_removes_workspace_when_run_raises(self):  # FR-5.9
        scratch = self.root / "tmp"
        scratch.mkdir()
        with mock.patch.object(tempfile, "tempdir", str(scratch)), \
                mock.patch.object(tr, "run_suite", side_effect=RuntimeError("boom")):
            with self.assertRaises(RuntimeError):
                tr.run_generated_suite(
                    feature_name="Login", page_class_code=PAGE_SRC, test_class_code=TEST_SRC,
                    java_package=PACKAGE, framework="JUnit 5", target_url="http://localhost:8080",
                )
        self.assertEqual(list(scratch.iterdir()), [])


class ToolchainTests(unittest.TestCase):
    def test_missing_mvn_is_reported(self):  # AC-24
        missing = tr.missing_toolchain("/nonexistent/path/to/mvn-xyz")
        self.assertIn("mvn", missing)

    def test_run_suite_returns_toolchain_missing_without_starting_anything(self):  # AC-24
        with tempfile.TemporaryDirectory() as tmp:
            result = tr.run_suite(Path(tmp), framework="JUnit 5", target_url="http://localhost:8080",
                                  mvn_executable="/nonexistent/path/to/mvn-xyz")
        self.assertEqual(result.status, tr.RunStatus.TOOLCHAIN_MISSING)
        self.assertIn("mvn", result.reason)
        self.assertEqual(result.test_cases, ())

    def test_missing_java_is_reported(self):  # AC-24
        real_which = shutil.which

        def fake_which(name, *args, **kwargs):
            return None if name == "java" else real_which(name, *args, **kwargs)

        with mock.patch.object(tr.shutil, "which", side_effect=fake_which):
            self.assertEqual(tr.missing_toolchain(), ["java"])

    def test_template_pom_is_present_and_pins_the_versions(self):  # plan §4.6
        pom = tr.TEMPLATE_POM.read_text(encoding="utf-8")
        for pinned in ("<playwright.version>1.47.0</playwright.version>",
                       "<junit.version>5.10.2</junit.version>",
                       "<testng.version>7.10.2</testng.version>",
                       "<surefire.version>3.2.5</surefire.version>",
                       "<maven.compiler.release>21</maven.compiler.release>",
                       "<id>junit5</id>", "<id>testng</id>"):
            self.assertIn(pinned, pom)


class RunnerIsolationTests(unittest.TestCase):
    """C-20 and C-27: the runner module imports nothing from the UI, and app.py starts no process."""

    def test_runner_does_not_import_streamlit_or_app(self):
        source = Path(tr.__file__).read_text(encoding="utf-8")
        for forbidden in ("import streamlit", "from streamlit", "import app", "from app "):
            self.assertNotIn(forbidden, source)

    def test_app_does_not_start_processes_or_read_environment(self):  # C-02, C-03, C-27
        source = (Path(tr.__file__).resolve().parent.parent / "app.py").read_text(encoding="utf-8")
        for forbidden in ("import subprocess", "from subprocess", "subprocess.", "os.environ",
                          "getenv"):
            self.assertNotIn(forbidden, source)


if __name__ == "__main__":
    unittest.main()
