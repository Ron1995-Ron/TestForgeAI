"""Offline AppTest checks for the backend panel in app.py (B-062, B-063, FR-036, C-24, C-38).

services.backend_client functions are patched, so no HTTP request is sent. Each test runs the real app script and
checks what the panel shows for each kind of result or failure.
"""

import unittest
from pathlib import Path
from unittest.mock import patch

from streamlit.testing.v1 import AppTest

from services import backend_client as bc

APP = str(Path(__file__).resolve().parent.parent / "app.py")
GENERATING = "Generate and run tests"
TARGET = "https://your-app.example.com/login"

SUITE = bc.GeneratedSuite(feature_name="Login", framework="JUNIT5", java_package="com.testforge.automation",
                          page_source="public class LoginPage {}", test_source="public class LoginTest {}")
RUN_PASSED = bc.RunSummary(
    outcome="PASSED", reason=None,
    tests=(bc.TestCase(class_name="LoginTest", name="signsIn", status="PASS", message=""),),
    output="BUILD SUCCESS", duration_ms=1200, workspace_removed=True)


def _values(elements) -> list[str]:
    return [element.value for element in elements]


class BackendPanelTests(unittest.TestCase):

    def test_generation_shows_suite_run_outcome_and_sends_the_framework_code(self):  # B-062, FR-036
        at = AppTest.from_file(APP, default_timeout=30).run()
        at.radio(key="backend_mode").set_value(GENERATING).run()
        at.text_area(key="backend_message").input("As a shopper I sign in with my email")
        at.text_input(key="backend_target_url").input(TARGET)
        at.text_input(key="backend_feature_name").input("Login")
        outcome = bc.ChatResult(mode="TEST_GENERATION", answer="Generated one test.", abstained=False, sources=(),
                                tool_calls=(bc.ToolCall(tool="inspectDom", arguments_summary="url", outcome="OK"),),
                                generated=SUITE, run=RUN_PASSED)
        with patch("services.backend_client.chat", return_value=outcome) as chat:
            at.button(key="backend_chat_button").click().run()

        self.assertEqual(_values(at.exception), [])
        self.assertEqual(chat.call_args.args[0], "As a shopper I sign in with my email")
        self.assertEqual(chat.call_args.kwargs["mode"], "TEST_GENERATION")
        self.assertEqual(chat.call_args.kwargs["framework"], "JUNIT5")
        self.assertEqual(chat.call_args.kwargs["target_url"], TARGET)
        self.assertEqual(chat.call_args.kwargs["feature_name"], "Login")
        self.assertIn("PASSED: every generated test passed.", _values(at.success))
        self.assertIn("public class LoginPage {}", _values(at.code))
        self.assertIn("public class LoginTest {}", _values(at.code))

    def test_failed_run_shows_the_outcome_and_reason(self):  # B-062
        at = AppTest.from_file(APP, default_timeout=30).run()
        at.radio(key="backend_mode").set_value(GENERATING).run()
        at.text_area(key="backend_message").input("As a shopper I sign in")
        at.text_input(key="backend_target_url").input(TARGET)
        at.text_input(key="backend_feature_name").input("Login")
        failed = bc.RunSummary(outcome="FAILED", reason="1 test failed",
                               tests=(), output="", duration_ms=900, workspace_removed=True)
        outcome = bc.ChatResult(mode="TEST_GENERATION", answer="", abstained=False, sources=(),
                                generated=SUITE, run=failed)
        with patch("services.backend_client.chat", return_value=outcome):
            at.button(key="backend_chat_button").click().run()

        self.assertIn("FAILED: 1 test failed", _values(at.error))
        self.assertEqual(_values(at.exception), [])

    def test_host_not_allowed_shows_the_allowed_hosts(self):  # B-063
        at = AppTest.from_file(APP, default_timeout=30).run()
        at.text_area(key="backend_message").input("Is the cart total shown?")
        failure = bc.BackendFailure("HOST_NOT_ALLOWED", bc.ERROR_MESSAGES["HOST_NOT_ALLOWED"],
                                    ("localhost", "127.0.0.1"))
        with patch("services.backend_client.chat", return_value=failure):
            at.button(key="backend_chat_button").click().run()

        self.assertIn(bc.ERROR_MESSAGES["HOST_NOT_ALLOWED"], _values(at.error))
        self.assertIn("Allowed hosts: localhost, 127.0.0.1", _values(at.caption))
        self.assertEqual(_values(at.exception), [])

    def test_unreachable_backend_is_an_alert_and_the_page_keeps_running(self):  # B-063, C-24
        at = AppTest.from_file(APP, default_timeout=30).run()
        at.text_input(key="backend_query").input("guest cart")
        failure = bc.BackendFailure("BACKEND_UNREACHABLE", bc.TRANSPORT_MESSAGES["BACKEND_UNREACHABLE"])
        with patch("services.backend_client.search", return_value=failure):
            at.button(key="backend_search_button").click().run()

        self.assertIn(bc.TRANSPORT_MESSAGES["BACKEND_UNREACHABLE"], _values(at.error))
        self.assertEqual(_values(at.exception), [])
        self.assertIn("Manual test cases appear here after you run Generate Test Suite.", _values(at.info))

    def test_search_shows_one_row_per_hit(self):  # B-062
        at = AppTest.from_file(APP, default_timeout=30).run()
        at.text_input(key="backend_query").input("guest cart")
        hit = bc.SearchHit(piece_id="p1", source="cart-spec.md", title="Cart", position=0,
                           text="Guest carts last seven days.", score=0.42)
        with patch("services.backend_client.search", return_value=bc.SearchResult("guest cart", 5, (hit,))):
            at.button(key="backend_search_button").click().run()

        self.assertEqual(_values(at.exception), [])
        self.assertEqual(len(at.dataframe), 1)

    def test_grounded_answer_shows_the_answer_and_a_citation_table(self):  # B-062
        at = AppTest.from_file(APP, default_timeout=30).run()
        at.text_area(key="backend_message").input("How long do guest carts last?")
        cite = bc.Citation(source="cart-spec.md", title="Cart", position=0, piece_id="p1")
        outcome = bc.ChatResult(mode="ANSWER", answer="Items stay in a guest cart for seven days.",
                                abstained=False, sources=(cite,))
        with patch("services.backend_client.chat", return_value=outcome):
            at.button(key="backend_chat_button").click().run()

        self.assertTrue(any("seven days" in value for value in _values(at.markdown)))
        self.assertEqual(len(at.dataframe), 1)
        self.assertEqual(_values(at.exception), [])

    def test_abstention_shows_the_refusal_text_and_no_sources(self):  # B-062
        at = AppTest.from_file(APP, default_timeout=30).run()
        at.text_area(key="backend_message").input("What is the warranty period?")
        outcome = bc.ChatResult(mode="ANSWER", answer="The knowledge base does not contain this information.",
                                abstained=True, sources=())
        with patch("services.backend_client.chat", return_value=outcome):
            at.button(key="backend_chat_button").click().run()

        self.assertIn("The knowledge base does not contain this information.", _values(at.info))
        self.assertEqual(len(at.dataframe), 0)

    def test_blank_target_url_blocks_the_generation_call(self):  # B-062
        at = AppTest.from_file(APP, default_timeout=30).run()
        at.radio(key="backend_mode").set_value(GENERATING).run()
        at.text_area(key="backend_message").input("As a shopper I sign in")
        at.text_input(key="backend_feature_name").input("Login")
        with patch("services.backend_client.chat") as chat:
            at.button(key="backend_chat_button").click().run()

        chat.assert_not_called()
        self.assertIn("Enter the target URL to generate and run tests.", _values(at.warning))


if __name__ == "__main__":
    unittest.main()
