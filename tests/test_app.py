"""T005 checks for app.py: constitution AST compliance and headless Streamlit smoke tests.

All generator calls are mocked, so there are no network calls and no credits are used.
load_dotenv is patched out, so the real .env is never read.
"""

import ast
import os
import unittest
from pathlib import Path
from unittest.mock import MagicMock, patch

from streamlit.testing.v1 import AppTest

from services import llm_client as llm
from services.llm_client import LLMAPIError, MalformedLLMOutputError
from services.test_runner import RunResult, RunStatus, TestCaseResult

ROOT = Path(__file__).resolve().parent.parent
APP = ROOT / "app.py"
FAKE_KEY = "sk-or-v1-FAKEKEYFORTESTSONLY0123456789"

CASES = [
    {"test_id": "TC-001", "category": "Positive", "title": "Valid sign-in",
     "preconditions": "Account exists", "steps": ["Open sign-in", "Submit"],
     "expected_result": "Order history shown"},
    {"test_id": "TC-002", "category": "Negative", "title": "Wrong password",
     "preconditions": "Account exists", "steps": ["Enter wrong password"],
     "expected_result": "Generic error shown"},
]
PAGE = ("package com.testforge.automation;\n\nimport com.microsoft.playwright.*;\n\n"
        "public class LoginPage {\n    public void open() {}\n}\n")
TEST = ("package com.testforge.automation;\n\nimport com.microsoft.playwright.*;\n"
        "import org.junit.jupiter.api.Test;\n\npublic class LoginTest {\n"
        "    @Test\n    void signsIn() {}\n}\n")


# --------------------------------------------------------------------------- #
# Constitution compliance (C-02, C-03, C-08, C-20)
# --------------------------------------------------------------------------- #


class AppConstitutionTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tree = ast.parse(APP.read_text(encoding="utf-8"))
        cls.source = APP.read_text(encoding="utf-8")

    def _imports(self):
        found = []
        for node in ast.walk(self.tree):
            if isinstance(node, ast.Import):
                found += [alias.name for alias in node.names]
            elif isinstance(node, ast.ImportFrom):
                found.append(node.module or "")
        return found

    def test_no_openai_prompts_dotenv_or_os_imports(self):  # C-03
        forbidden = {"openai", "prompts", "dotenv", "os", "requests", "httpx", "httpx2"}
        roots = {name.split(".")[0] for name in self._imports()}
        self.assertFalse(roots & forbidden, roots & forbidden)

    def test_project_imports_limited_to_services_and_utils(self):  # C-20
        project = {name for name in self._imports()
                   if name.split(".")[0] in {"services", "utils", "prompts", "app"}}
        self.assertTrue(project)
        for name in project:
            # services.backend_client is the only route to spring-backend (FR-036, B-060).
            self.assertIn(name, {"services.llm_client", "services.test_runner", "services.backend_client",
                                 "utils.exporter"}, name)

    def test_test_runner_import_is_public_api_only(self):  # C-27, plan §4.5
        public = {"RunStatus", "RunResult", "run_generated_suite", "validate_target_url"}
        imported = set()
        for node in ast.walk(self.tree):
            if isinstance(node, ast.ImportFrom) and node.module == "services.test_runner":
                imported |= {alias.name for alias in node.names}
        self.assertTrue(imported)
        self.assertLessEqual(imported, public, imported - public)

    def test_no_process_or_filesystem_modules(self):  # C-02, C-27: app.py starts no process
        forbidden_modules = {"subprocess", "shutil", "tempfile", "signal", "queue", "threading"}
        roots = {name.split(".")[0] for name in self._imports()}
        self.assertFalse(roots & forbidden_modules, roots & forbidden_modules)
        for node in ast.walk(self.tree):
            if isinstance(node, ast.Attribute):
                self.assertNotIn(node.attr, {"Popen", "killpg", "kill", "rmtree", "mkdtemp"},
                                 node.attr)

    def test_no_direct_sdk_or_env_access(self):  # C-02, C-03, C-08
        for node in ast.walk(self.tree):
            if isinstance(node, ast.Attribute):
                self.assertNotIn(node.attr, {"chat", "completions", "environ", "getenv"},
                                 node.attr)
            if isinstance(node, ast.Name):
                self.assertNotIn(node.id, {"OpenAI", "openai", "os"}, node.id)

    def test_no_prompt_text_in_app(self):  # C-03
        text = self.source.lower()
        for marker in ("you are a", "return one json", "json object", "system prompt"):
            self.assertNotIn(marker, text, marker)

    def test_no_unexpected_module_level_work(self):
        # Module-level statements should be definitions, plus the single main() call.
        calls = [node for node in self.tree.body if isinstance(node, ast.Expr)
                 and isinstance(node.value, ast.Call)]
        self.assertEqual(len(calls), 1)
        self.assertEqual(getattr(calls[0].value.func, "id", None), "main")


# --------------------------------------------------------------------------- #
# Headless smoke tests
# --------------------------------------------------------------------------- #


class AppSmokeTests(unittest.TestCase):
    def setUp(self):
        env = patch.dict(os.environ, {"OPENROUTER_API_KEY": FAKE_KEY}, clear=False)
        env.start()
        self.addCleanup(env.stop)
        dotenv = patch.object(llm, "load_dotenv")
        dotenv.start()
        self.addCleanup(dotenv.stop)

        self.manual = patch.object(llm, "generate_manual_test_cases",
                                   return_value=(CASES, [])).start()
        self.java = patch.object(llm, "generate_java_pom", return_value={
            "feature_name": "Login", "page_class_code": PAGE, "test_class_code": TEST,
        }).start()
        self.client = patch.object(llm, "get_client", return_value=MagicMock()).start()
        self.addCleanup(patch.stopall)

    # helpers -------------------------------------------------------------- #

    def _app(self):
        return AppTest.from_file(str(APP), default_timeout=30).run()

    @staticmethod
    def _button(at, label):
        matches = [b for b in at.button if b.label == label]
        assert matches, f"no button labelled {label!r}"
        return matches[0]

    @staticmethod
    def _error_text(at):
        return " | ".join(e.value for e in at.error)

    def _fill(self, at, story="As a shopper I want to sign in", ac="- Valid creds work"):
        at.text_area(key="story_text").input(story)
        at.text_area(key="acceptance_criteria").input(ac)
        return at.run()

    def _generate(self, at):
        return self._button(at, "Generate Test Suite").click().run()

    # tests ---------------------------------------------------------------- #

    def test_loads_clean_with_presets_from_defaults(self):
        at = self._app()
        self.assertEqual(list(at.exception), [])
        self.assertEqual(self._error_text(at), "")
        self.assertEqual(list(at.sidebar.selectbox(key="model_preset").options),
                         list(llm.DEFAULT_MODELS))
        self.assertEqual(at.sidebar.text_input(key="java_package").value,
                         "com.testforge.automation")
        self.assertEqual(at.sidebar.radio(key="framework").value, "JUnit 5")

    def test_missing_key_shows_env_error_without_crashing(self):  # AC-10
        with patch.dict(os.environ, {}, clear=True):
            at = self._app()
        self.assertEqual(list(at.exception), [])
        self.assertIn(".env", self._error_text(at))

    def test_empty_story_blocks_generation_without_call(self):  # AC-01
        at = self._app()
        self._generate(at)
        self.assertIn("Enter a user story", self._error_text(at))
        self.manual.assert_not_called()
        self.java.assert_not_called()

    def test_invalid_custom_model_shows_inline_error_and_blocks(self):  # AC-02
        at = self._app()
        at.sidebar.text_input(key="custom_model_id").input("bad-id")
        at = at.run()
        self.assertIn("not a valid model ID", self._error_text(at))
        at.text_area(key="story_text").input("A story")
        at = at.run()
        self._generate(at)
        self.manual.assert_not_called()

    def test_invalid_java_package_shows_inline_error_and_blocks(self):  # AC-16
        at = self._app()
        at.sidebar.text_input(key="java_package").input("Com.Bad")
        at = at.run()
        self.assertIn("Com.Bad", self._error_text(at))
        at.text_area(key="story_text").input("A story")
        at = at.run()
        self._generate(at)
        self.manual.assert_not_called()
        self.java.assert_not_called()

    def test_successful_generation_populates_session_state_and_results(self):
        at = self._fill(self._app())
        self._generate(at)
        self.assertEqual(list(at.exception), [])
        self.assertEqual(self._error_text(at), "")
        self.assertEqual(at.session_state["manual_cases"], CASES)
        self.assertEqual(at.session_state["java_result"]["feature_name"], "Login")
        self.assertEqual(len(at.dataframe), 1)
        code_values = [c.value.strip() for c in at.code]
        self.assertIn(PAGE.strip(), code_values)
        self.assertIn(TEST.strip(), code_values)

    def test_default_model_and_package_sent_to_generators(self):
        at = self._fill(self._app())
        self._generate(at)
        self.assertEqual(self.manual.call_args.kwargs["model"], llm.DEFAULT_MODELS[0])
        self.assertEqual(self.java.call_args.kwargs["java_package"], "com.testforge.automation")
        self.assertEqual(self.java.call_args.kwargs["framework"], "JUnit 5")

    def test_custom_model_overrides_preset(self):
        at = self._app()
        at.sidebar.text_input(key="custom_model_id").input("vendor/custom-model")
        at = self._fill(at.run())
        self._generate(at)
        self.assertEqual(self.manual.call_args.kwargs["model"], "vendor/custom-model")

    def test_manual_failure_does_not_hide_java_result(self):  # FR-4.6, FR-4.2
        self.manual.side_effect = MalformedLLMOutputError("bad", raw_output="not json")
        at = self._generate(self._fill(self._app()))
        self.assertIn("unexpected response", self._error_text(at))
        self.assertEqual(at.session_state["manual_raw_output"], "not json")
        self.assertIsNotNone(at.session_state["java_result"])
        code_values = [c.value.strip() for c in at.code]
        self.assertIn(PAGE.strip(), code_values)  # Java tabs still render
        self.assertIn(TEST.strip(), code_values)

    def test_java_malformed_output_surfaces_error_and_raw(self):  # AC-11
        self.java.side_effect = MalformedLLMOutputError("bad", raw_output="<html>")
        at = self._generate(self._fill(self._app()))
        self.assertIn("unexpected response", self._error_text(at))
        self.assertEqual(at.session_state["java_raw_output"], "<html>")
        self.assertIsNone(at.session_state["java_result"])
        self.assertIsNotNone(at.session_state["manual_cases"])

    def test_rate_limit_error_shown(self):  # AC-12
        self.manual.side_effect = LLMAPIError(429, "slow down")
        at = self._generate(self._fill(self._app()))
        self.assertIn("rate limit", self._error_text(at).lower())

    def test_framework_change_keeps_results(self):  # AC-13
        at = self._generate(self._fill(self._app()))
        at.sidebar.radio(key="framework").set_value("TestNG").run()
        self.assertEqual(at.session_state["java_result"]["feature_name"], "Login")
        self.assertIsNotNone(at.session_state["manual_cases"])

    def test_rerun_without_click_does_not_call_llm(self):  # AC-14
        at = self._generate(self._fill(self._app()))
        self.assertEqual(self.manual.call_count, 1)
        at.run()  # what a download-button rerun looks like
        at.run()
        self.assertEqual(self.manual.call_count, 1)
        self.assertEqual(self.java.call_count, 1)

    def test_load_sample_fills_story_and_criteria(self):  # FR-1.7
        at = self._app()
        self._button(at, "Load Sample User Story").click().run()
        self.assertIn("sign in", at.text_area(key="story_text").value.lower())
        self.assertIn("Five failed attempts", at.text_area(key="acceptance_criteria").value)

    def test_results_persist_when_new_inputs_entered_without_clicking(self):
        at = self._generate(self._fill(self._app()))
        at.text_area(key="story_text").input("Something else entirely").run()
        self.assertEqual(len(at.session_state["manual_cases"]), 2)


# --------------------------------------------------------------------------- #
# T008: Target URL, Run Playwright Tests, live log, and summary (FR-5, AC-18 to AC-27)
# --------------------------------------------------------------------------- #

PASS_CASE = TestCaseResult("com.testforge.automation.LoginTest", "signsIn", "PASS", "")
FAIL_CASE = TestCaseResult("com.testforge.automation.LoginTest", "wrongPassword", "FAIL",
                           "expected Dashboard but was Login")
RUN_URL = "https://shop.example.org"


def _run_result(status=RunStatus.PASSED, cases=(), reason="", log="", framework="JUnit 5"):
    return RunResult(status=status, framework=framework, test_cases=tuple(cases),
                     log=log, reason=reason)


class RunPlaywrightTests(unittest.TestCase):
    """The Java POM tab's Target URL, Run button, live log, and summary. The runner is mocked,
    so no Maven, browser, or network is used. Generators are mocked as in AppSmokeTests."""

    def setUp(self):
        env = patch.dict(os.environ, {"OPENROUTER_API_KEY": FAKE_KEY}, clear=False)
        env.start()
        self.addCleanup(env.stop)
        dotenv = patch.object(llm, "load_dotenv")
        dotenv.start()
        self.addCleanup(dotenv.stop)
        self.manual = patch.object(llm, "generate_manual_test_cases",
                                   return_value=(CASES, [])).start()
        self.java = patch.object(llm, "generate_java_pom", return_value={
            "feature_name": "Login", "page_class_code": PAGE, "test_class_code": TEST,
        }).start()
        patch.object(llm, "get_client", return_value=MagicMock()).start()
        self.run = patch("services.test_runner.run_generated_suite",
                         return_value=_run_result(cases=[PASS_CASE], log="ok")).start()
        self.addCleanup(patch.stopall)

    # helpers -------------------------------------------------------------- #

    def _generated(self):
        at = AppTest.from_file(str(APP), default_timeout=30).run()
        at.text_area(key="story_text").input("As a shopper I want to sign in")
        at.text_area(key="acceptance_criteria").input("- Valid creds work")
        at = at.run()
        return self._click_generate(at)

    @staticmethod
    def _click_generate(at):
        return [b for b in at.button if b.label == "Generate Test Suite"][0].click().run()

    @staticmethod
    def _run_button(at):
        matches = [b for b in at.button if b.label == "Run Playwright Tests"]
        assert matches, "Run Playwright Tests button not rendered"
        return matches[0]

    @staticmethod
    def _errors(at):
        return " | ".join(e.value for e in at.error)

    @staticmethod
    def _tables_text(at):
        return " ".join(str(df.value) for df in at.dataframe)

    @staticmethod
    def _code_text(at):
        return "\n".join(c.value for c in at.code)

    def _with_url(self, at, url):
        at.text_input(key="target_url").input(url)
        return at.run()

    # tests ---------------------------------------------------------------- #

    def test_run_section_hidden_until_a_suite_is_generated(self):  # FR-5.2
        at = AppTest.from_file(str(APP), default_timeout=30).run()
        self.assertEqual([b for b in at.button if b.label == "Run Playwright Tests"], [])

    def test_blank_url_disables_run_and_starts_nothing(self):  # FR-5.1, AC-18
        at = self._generated()
        self.assertTrue(self._run_button(at).disabled)
        self.assertIn("Enter a target URL", " ".join(c.value for c in at.caption))
        self.run.assert_not_called()

    def test_invalid_url_shows_inline_error_and_disables_run(self):  # AC-18
        at = self._with_url(self._generated(), "ftp://example.com")
        self.assertIn("http://", self._errors(at))
        self.assertTrue(self._run_button(at).disabled)
        self.run.assert_not_called()

    def test_valid_url_runs_generated_suite_with_its_framework_and_package(self):  # AC-19, AC-26
        at = self._with_url(self._generated(), RUN_URL)
        self.assertFalse(self._run_button(at).disabled)
        self._run_button(at).click().run()
        kwargs = self.run.call_args.kwargs
        self.assertEqual(kwargs["target_url"], RUN_URL)
        self.assertEqual(kwargs["framework"], "JUnit 5")
        self.assertEqual(kwargs["java_package"], "com.testforge.automation")
        self.assertEqual(kwargs["feature_name"], "Login")
        self.assertEqual(kwargs["page_class_code"], PAGE)
        self.assertEqual(self.manual.call_count, 1, "running tests must not call the LLM")
        self.assertEqual(self.java.call_count, 1, "running tests must not call the LLM")

    def test_passed_run_shows_success_and_per_test_rows(self):  # AC-20
        at = self._with_url(self._generated(), RUN_URL)
        at = self._run_button(at).click().run()
        self.assertEqual(list(at.exception), [])
        self.assertEqual(at.session_state["run_result"].status, RunStatus.PASSED)
        self.assertTrue(any("PASSED" in s.value for s in at.success))
        self.assertIn("signsIn", self._tables_text(at))

    def test_failed_run_shows_failure_status_and_message(self):  # AC-21
        self.run.return_value = _run_result(
            RunStatus.FAILED, cases=[PASS_CASE, FAIL_CASE], reason="1 of 2 tests failed or errored.")
        at = self._with_url(self._generated(), RUN_URL)
        at = self._run_button(at).click().run()
        self.assertIn("FAILED", self._errors(at))
        self.assertIn("expected Dashboard but was Login", self._tables_text(at))

    def test_timeout_shows_timeout_status(self):  # AC-22
        self.run.return_value = _run_result(
            RunStatus.TIMEOUT, reason="The run was stopped after 120 seconds.")
        at = self._with_url(self._generated(), RUN_URL)
        at = self._run_button(at).click().run()
        self.assertIn("TIMEOUT", self._errors(at))
        self.assertIn("120 seconds", self._errors(at))

    def test_missing_toolchain_shows_the_missing_tool(self):  # AC-24
        self.run.return_value = _run_result(
            RunStatus.TOOLCHAIN_MISSING, reason="Not found on the PATH: mvn.")
        at = self._with_url(self._generated(), RUN_URL)
        at = self._run_button(at).click().run()
        self.assertIn("TOOLCHAIN_MISSING", self._errors(at))
        self.assertIn("mvn", self._errors(at))

    def test_build_error_keeps_compiler_output_in_the_log(self):  # AC-29
        log = "[ERROR] LoginTest.java: COMPILATION ERROR : cannot find symbol"
        self.run.return_value = _run_result(
            RunStatus.BUILD_ERROR, log=log, reason="The generated code did not compile.")
        at = self._with_url(self._generated(), RUN_URL)
        at = self._run_button(at).click().run()
        self.assertIn("BUILD_ERROR", self._errors(at))
        self.assertIn("COMPILATION ERROR", self._code_text(at))

    def test_live_lines_are_streamed_and_full_log_is_kept(self):  # AC-23, FR-5.5
        def fake_run(**kwargs):
            on_output = kwargs["on_output"]
            on_output("stdout", "BUILD STARTED")
            on_output("stderr", "warning line")
            return _run_result(cases=[PASS_CASE], log="BUILD STARTED\n[stderr] warning line")

        self.run.side_effect = fake_run
        at = self._with_url(self._generated(), RUN_URL)
        at = self._run_button(at).click().run()
        self.assertIn("[stderr] warning line", self._code_text(at))
        self.assertEqual(at.session_state["run_log"], "BUILD STARTED\n[stderr] warning line")

    def test_run_uses_framework_the_suite_was_generated_with(self):  # AC-27, FR-5.8
        at = self._generated()  # generated with JUnit 5
        at.sidebar.radio(key="framework").set_value("TestNG").run()
        at = self._with_url(at, RUN_URL)
        self._run_button(at).click().run()
        self.assertEqual(self.run.call_args.kwargs["framework"], "JUnit 5")

    def test_unexpected_runner_error_is_shown_not_raised(self):  # C-24
        self.run.side_effect = RuntimeError("boom")
        at = self._with_url(self._generated(), RUN_URL)
        at = self._run_button(at).click().run()
        self.assertEqual(list(at.exception), [])
        self.assertIn("could not finish", self._errors(at))

    def test_generating_again_clears_the_previous_run(self):  # FR-1.4 interplay
        at = self._with_url(self._generated(), RUN_URL)
        at = self._run_button(at).click().run()
        self.assertIsNotNone(at.session_state["run_result"])
        at = self._click_generate(at)
        self.assertIsNone(at.session_state["run_result"])
        self.assertEqual(at.session_state["run_log"], "")


if __name__ == "__main__":
    unittest.main()
