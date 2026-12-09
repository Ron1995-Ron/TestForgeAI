"""T002 checks for services/llm_client.py. No network, no API key, no credits.

All OpenRouter traffic is replaced by a MagicMock client. load_dotenv is patched
out so the real .env file is never read.
"""

import json
import os
import unittest
from types import SimpleNamespace
from unittest.mock import MagicMock, patch

import httpx2
from openai import (
    APIConnectionError,
    APIStatusError,
    AuthenticationError,
    BadRequestError,
    RateLimitError,
)

from services import llm_client as llm
from services.llm_client import (
    MalformedLLMOutputError,
    LLMAPIError,
    MissingAPIKeyError,
)

KEY = "sk-or-v1-abcdef0123456789TESTONLY"
REQUEST = httpx2.Request("POST", "https://openrouter.ai/api/v1/chat/completions")


def _status_error(cls, status, message):
    response = httpx2.Response(status, request=REQUEST, json={"error": {"message": message}})
    return cls(message=message, response=response, body={"error": {"message": message}})


def _reply(content):
    return SimpleNamespace(choices=[SimpleNamespace(message=SimpleNamespace(content=content))])


def _client(*side_effects):
    client = MagicMock()
    client.api_key = KEY
    client.chat.completions.create.side_effect = list(side_effects)
    return client


MANUAL_PAYLOAD = {
    "test_cases": [
        {"test_id": "TC-001", "category": "Positive", "title": "Valid login",
         "preconditions": "Account exists", "steps": ["Open page", "Sign in"],
         "expected_result": "Dashboard shown"},
        {"test_id": "TC-002", "category": "Negative", "title": "Wrong password",
         "preconditions": "Account exists", "steps": ["Enter bad password"],
         "expected_result": "Error shown"},
        {"test_id": "TC-003", "category": "Edge", "title": "Very long email",
         "preconditions": "None", "steps": ["Enter 254-char email"],
         "expected_result": "Accepted or rejected cleanly"},
        {"test_id": "TC-004", "category": "Boundary", "title": "Password at 8 chars",
         "preconditions": "None", "steps": ["Enter 8-char password"],
         "expected_result": "Accepted"},
    ]
}

JAVA_PAGE = """package com.testforge.automation;

import com.microsoft.playwright.*;

public class LoginPage {
    private final Page page;
    private final Locator emailInput;
    private final Locator signInButton;

    public LoginPage(Page page) {
        this.page = page;
        this.emailInput = page.getByLabel("Email");
        this.signInButton = page.getByRole(AriaRole.BUTTON);
    }

    public void login(String email) {
        emailInput.fill(email);
        signInButton.click();
    }
}
"""

JUNIT_TEST = """package com.testforge.automation;

import com.microsoft.playwright.*;
import org.junit.jupiter.api.Test;

public class LoginTest {
    private static final String DEFAULT_BASE_URL = "http://localhost:8080";
    private static final String BASE_URL = System.getProperty("testforge.baseUrl", DEFAULT_BASE_URL);

    @Test
    void validLoginShowsDashboard() {
        // arrange, act, assert
    }
}
"""

TESTNG_TEST = """package com.testforge.automation;

import com.microsoft.playwright.*;
import org.testng.annotations.Test;

public class LoginTest {
    private static final String DEFAULT_BASE_URL = "http://localhost:8080";
    private static final String BASE_URL = System.getProperty("testforge.baseUrl", DEFAULT_BASE_URL);

    @Test
    public void validLoginShowsDashboard() {
        // arrange, act, assert
    }
}
"""


class ResolveModelTests(unittest.TestCase):
    def test_custom_overrides_preset(self):
        self.assertEqual(llm.resolve_model("anthropic/claude-sonnet-5.5", "vendor/model"),
                         "vendor/model")

    def test_preset_used_when_custom_blank(self):
        self.assertEqual(llm.resolve_model("anthropic/claude-sonnet-5.5", "  "),
                         "anthropic/claude-sonnet-5.5")

    def test_preset_none_and_valid_custom(self):
        self.assertEqual(llm.resolve_model(None, "vendor/model"), "vendor/model")

    def test_invalid_custom_id_rejected(self):  # AC-02
        with self.assertRaises(ValueError):
            llm.resolve_model("", "bad-id")

    def test_nested_slash_rejected(self):
        with self.assertRaises(ValueError):
            llm.resolve_model(None, "a/b/c")

    def test_nothing_chosen_rejected(self):
        with self.assertRaises(ValueError):
            llm.resolve_model("", "")

    def test_suffixed_slug_accepted(self):
        self.assertEqual(llm.resolve_model(None, "nvidia/nemotron-3-ultra:free"),
                         "nvidia/nemotron-3-ultra:free")


class LoadApiKeyTests(unittest.TestCase):
    def _load(self, env):
        with patch.object(llm, "load_dotenv"), patch.dict(os.environ, env, clear=True):
            return llm.load_api_key()

    def test_unset_raises(self):  # AC-10 precondition
        with self.assertRaises(MissingAPIKeyError) as ctx:
            self._load({})
        self.assertIn(".env", str(ctx.exception))

    def test_blank_raises(self):
        with self.assertRaises(MissingAPIKeyError):
            self._load({"OPENROUTER_API_KEY": "   "})

    def test_placeholder_raises(self):
        with self.assertRaises(MissingAPIKeyError) as ctx:
            self._load({"OPENROUTER_API_KEY": "your_key_here"})
        self.assertIn("placeholder", str(ctx.exception))

    def test_real_value_returned_stripped(self):
        self.assertEqual(self._load({"OPENROUTER_API_KEY": f"  {KEY}  "}), KEY)

    def test_dotenv_loads_project_env_path(self):
        with patch.object(llm, "load_dotenv") as loader, \
                patch.dict(os.environ, {"OPENROUTER_API_KEY": KEY}, clear=True):
            llm.load_api_key()
        loader.assert_called_once_with(llm.ENV_PATH)


class JavaPackageTests(unittest.TestCase):
    def test_default_is_valid(self):
        self.assertEqual(llm.validate_java_package(llm.JAVA_PACKAGE_DEFAULT),
                         "com.testforge.automation")

    def test_strips_whitespace(self):
        self.assertEqual(llm.validate_java_package("  com.acme.qa  "), "com.acme.qa")

    def test_invalid_names_rejected(self):  # AC-16
        for bad in ["Com.Bad", "com..x", "1abc", "com.test-pkg", "com.class",
                    "com.new.app", "", "   ", ".com", "com.", "_com.x"]:
            with self.subTest(name=bad):
                with self.assertRaises(ValueError):
                    llm.validate_java_package(bad)

    def test_apply_replaces_wrong_package(self):  # AC-15
        out = llm.apply_java_package(
            "package com.testforge.generated;\n\nclass X {}", "com.testforge.automation")
        self.assertEqual(out, "package com.testforge.automation;\n\nclass X {}")

    def test_apply_prepends_when_missing(self):  # AC-15
        out = llm.apply_java_package("\nclass X {}", "com.testforge.automation")
        self.assertTrue(out.startswith("package com.testforge.automation;\n\n"))
        self.assertEqual(out.count("package "), 1)

    def test_apply_removes_duplicate_package_lines(self):  # AC-15
        src = "package a.b;\npackage c.d;\nclass X {}"
        out = llm.apply_java_package(src, "com.testforge.automation")
        self.assertEqual(out.count("package "), 1)
        self.assertIn("package com.testforge.automation;", out)
        self.assertNotIn("c.d", out)

    def test_apply_does_not_touch_package_word_inside_code(self):
        src = 'package com.x;\nclass X { String s = "package nope;"; }'
        out = llm.apply_java_package(src, "com.testforge.automation")
        self.assertIn('"package nope;"', out)


class ParsingTests(unittest.TestCase):
    def test_plain_json(self):
        self.assertEqual(llm.parse_json_object('{"a": 1}'), {"a": 1})

    def test_fenced_json_stripped(self):  # spec: strip accidental markdown fences
        self.assertEqual(llm.parse_json_object('```json\n{"a": 1}\n```'), {"a": 1})

    def test_bare_fence_stripped(self):
        self.assertEqual(llm.parse_json_object('```\n{"a": 2}\n```'), {"a": 2})

    def test_prose_then_fence(self):
        text = 'Here you go:\n```json\n{"a": 3}\n```\nLet me know.'
        self.assertEqual(llm.parse_json_object(text), {"a": 3})

    def test_empty_rejected(self):
        with self.assertRaises(MalformedLLMOutputError):
            llm.parse_json_object("   ")

    def test_none_rejected(self):
        with self.assertRaises(MalformedLLMOutputError):
            llm.parse_json_object(None)

    def test_non_json_rejected_with_raw(self):  # AC-11
        with self.assertRaises(MalformedLLMOutputError) as ctx:
            llm.parse_json_object("Sure! Here are the tests.")
        self.assertEqual(ctx.exception.raw_output, "Sure! Here are the tests.")

    def test_json_array_rejected(self):
        with self.assertRaises(MalformedLLMOutputError):
            llm.parse_json_object("[1, 2, 3]")

    def test_user_message_is_safe_and_fixed(self):
        err = MalformedLLMOutputError("internal detail", "raw")
        self.assertEqual(str(err), "The model returned an unexpected response. "
                                   "Try again or choose a different model.")


class ChatJsonTests(unittest.TestCase):
    def _call(self, client):
        return llm.chat_json(client, model="vendor/model",
                             system_prompt="sys", user_prompt="usr")

    def test_success_returns_dict_and_requests_json_mode(self):
        client = _client(_reply(json.dumps(MANUAL_PAYLOAD)))
        result = self._call(client)
        self.assertEqual(result, MANUAL_PAYLOAD)
        kwargs = client.chat.completions.create.call_args.kwargs
        self.assertEqual(kwargs["response_format"], {"type": "json_object"})
        self.assertEqual(kwargs["model"], "vendor/model")
        self.assertEqual(kwargs["messages"][0], {"role": "system", "content": "sys"})

    def test_fenced_reply_parsed(self):
        client = _client(_reply("```json\n" + json.dumps({"x": 1}) + "\n```"))
        self.assertEqual(self._call(client), {"x": 1})

    def test_400_retries_once_without_response_format(self):
        client = _client(
            _status_error(BadRequestError, 400, "response_format not supported"),
            _reply(json.dumps({"x": 2})),
        )
        self.assertEqual(self._call(client), {"x": 2})
        self.assertEqual(client.chat.completions.create.call_count, 2)
        second_kwargs = client.chat.completions.create.call_args_list[1].kwargs
        self.assertNotIn("response_format", second_kwargs)

    def test_400_twice_maps_to_api_error(self):
        client = _client(
            _status_error(BadRequestError, 400, "bad"),
            _status_error(BadRequestError, 400, "still bad"),
        )
        with self.assertRaises(LLMAPIError) as ctx:
            self._call(client)
        self.assertEqual(ctx.exception.status_code, 400)

    def test_429_maps_to_rate_limit_message_without_key(self):  # AC-12
        leaked = f"rate limited for key {KEY}"
        client = _client(_status_error(RateLimitError, 429, leaked))
        with self.assertRaises(LLMAPIError) as ctx:
            self._call(client)
        self.assertEqual(ctx.exception.status_code, 429)
        self.assertIn("rate limit", str(ctx.exception).lower())
        self.assertNotIn(KEY, str(ctx.exception))

    def test_generic_http_error_reason_is_redacted(self):  # FR-4.3, C-07
        client = _client(_status_error(APIStatusError, 500, f"upstream failed for {KEY}"))
        with self.assertRaises(LLMAPIError) as ctx:
            self._call(client)
        message = str(ctx.exception)
        self.assertIn("HTTP 500", message)
        self.assertIn("[REDACTED]", message)
        self.assertNotIn(KEY, message)

    def test_key_shaped_token_redacted_even_if_not_client_key(self):
        other = "sk-or-v1-0000000000000000OTHER"
        client = _client(_status_error(APIStatusError, 502, f"bad token {other}"))
        with self.assertRaises(LLMAPIError) as ctx:
            self._call(client)
        self.assertNotIn(other, str(ctx.exception))

    def test_401_points_to_env_without_key(self):
        client = _client(_status_error(AuthenticationError, 401, f"invalid key {KEY}"))
        with self.assertRaises(LLMAPIError) as ctx:
            self._call(client)
        message = str(ctx.exception)
        self.assertIn("401", message)
        self.assertIn("OPENROUTER_API_KEY", message)
        self.assertNotIn(KEY, message)

    def test_connection_error_has_no_status(self):
        client = _client(APIConnectionError(request=REQUEST))
        with self.assertRaises(LLMAPIError) as ctx:
            self._call(client)
        self.assertIsNone(ctx.exception.status_code)
        self.assertIn("network", str(ctx.exception).lower())

    def test_non_json_reply_raises_malformed(self):  # AC-11
        client = _client(_reply("I cannot help with that."))
        with self.assertRaises(MalformedLLMOutputError):
            self._call(client)

    def test_reply_without_choices_raises_malformed(self):
        client = _client(SimpleNamespace(choices=[]))
        with self.assertRaises(MalformedLLMOutputError):
            self._call(client)

    def test_null_content_raises_malformed(self):
        client = _client(_reply(None))
        with self.assertRaises(MalformedLLMOutputError):
            self._call(client)


class ManualTestValidationTests(unittest.TestCase):
    def test_valid_payload_has_no_warnings(self):
        cases, warnings = llm.validate_manual_test_cases(MANUAL_PAYLOAD)
        self.assertEqual(len(cases), 4)
        self.assertEqual(warnings, [])

    def test_missing_category_is_a_warning_not_error(self):  # FR-2.3
        payload = {"test_cases": MANUAL_PAYLOAD["test_cases"][:2]}  # Positive, Negative
        cases, warnings = llm.validate_manual_test_cases(payload)
        self.assertEqual(len(cases), 2)
        self.assertEqual(len(warnings), 1)
        self.assertIn("Edge", warnings[0])
        self.assertIn("Boundary", warnings[0])

    def test_extra_keys_dropped(self):
        payload = {"test_cases": [dict(MANUAL_PAYLOAD["test_cases"][0], priority="High")]}
        cases, _ = llm.validate_manual_test_cases(payload)
        self.assertNotIn("priority", cases[0])
        self.assertEqual(set(cases[0]), {"test_id", "category", "title", "preconditions",
                                         "steps", "expected_result"})

    def test_category_case_normalised(self):
        payload = {"test_cases": [dict(MANUAL_PAYLOAD["test_cases"][0], category="positive")]}
        cases, _ = llm.validate_manual_test_cases(payload)
        self.assertEqual(cases[0]["category"], "Positive")

    def test_unknown_category_rejected(self):
        payload = {"test_cases": [dict(MANUAL_PAYLOAD["test_cases"][0], category="Smoke")]}
        with self.assertRaises(MalformedLLMOutputError):
            llm.validate_manual_test_cases(payload)

    def test_duplicate_id_rejected(self):
        cases = MANUAL_PAYLOAD["test_cases"]
        with self.assertRaises(MalformedLLMOutputError) as ctx:
            llm.validate_manual_test_cases({"test_cases": [cases[0], cases[0]]})
        self.assertIn("duplicate", ctx.exception.detail)

    def test_missing_key_rejected(self):
        case = dict(MANUAL_PAYLOAD["test_cases"][0])
        del case["expected_result"]
        with self.assertRaises(MalformedLLMOutputError):
            llm.validate_manual_test_cases({"test_cases": [case]})

    def test_empty_steps_rejected(self):
        case = dict(MANUAL_PAYLOAD["test_cases"][0], steps=[])
        with self.assertRaises(MalformedLLMOutputError):
            llm.validate_manual_test_cases({"test_cases": [case]})

    def test_blank_title_rejected(self):
        case = dict(MANUAL_PAYLOAD["test_cases"][0], title="   ")
        with self.assertRaises(MalformedLLMOutputError):
            llm.validate_manual_test_cases({"test_cases": [case]})

    def test_empty_list_rejected(self):
        with self.assertRaises(MalformedLLMOutputError):
            llm.validate_manual_test_cases({"test_cases": []})

    def test_missing_top_level_rejected(self):
        with self.assertRaises(MalformedLLMOutputError):
            llm.validate_manual_test_cases({"cases": []})


class JavaPomValidationTests(unittest.TestCase):
    PACKAGE = "com.testforge.automation"

    def _payload(self, page=JAVA_PAGE, test=JUNIT_TEST, feature="Login"):
        return {"feature_name": feature, "page_class_code": page, "test_class_code": test}

    def test_junit_payload_passes(self):
        out = llm.validate_java_pom(self._payload(), "JUnit 5", self.PACKAGE)
        self.assertEqual(out["feature_name"], "Login")
        self.assertIn("public class LoginPage", out["page_class_code"])

    def test_testng_payload_passes(self):  # AC-07
        out = llm.validate_java_pom(self._payload(test=TESTNG_TEST), "TestNG", self.PACKAGE)
        self.assertIn("org.testng.annotations.Test", out["test_class_code"])

    def test_wrong_framework_rejected(self):  # AC-06, AC-07
        with self.assertRaises(MalformedLLMOutputError):
            llm.validate_java_pom(self._payload(test=JUNIT_TEST), "TestNG", self.PACKAGE)
        with self.assertRaises(MalformedLLMOutputError):
            llm.validate_java_pom(self._payload(test=TESTNG_TEST), "JUnit 5", self.PACKAGE)

    def test_model_package_corrected_in_both_files(self):  # AC-15
        page = JAVA_PAGE.replace("com.testforge.automation", "com.testforge.generated")
        test = JUNIT_TEST.replace("com.testforge.automation", "com.other.pkg")
        out = llm.validate_java_pom(self._payload(page=page, test=test), "JUnit 5", self.PACKAGE)
        for src in (out["page_class_code"], out["test_class_code"]):
            self.assertEqual(src.count("package "), 1)
            self.assertTrue(src.startswith(f"package {self.PACKAGE};"))

    def test_missing_package_line_added(self):  # AC-15
        page = JAVA_PAGE.split("\n", 2)[2]  # drop the package line and the blank line
        out = llm.validate_java_pom(self._payload(page=page), "JUnit 5", self.PACKAGE)
        self.assertTrue(out["page_class_code"].startswith(f"package {self.PACKAGE};"))

    def test_custom_package_applied(self):  # FR-1.5 / FR-3.6
        out = llm.validate_java_pom(self._payload(), "JUnit 5", "com.acme.qa")
        self.assertTrue(out["page_class_code"].startswith("package com.acme.qa;"))
        self.assertTrue(out["test_class_code"].startswith("package com.acme.qa;"))

    def test_invalid_package_raises_value_error(self):  # AC-16
        with self.assertRaises(ValueError):
            llm.validate_java_pom(self._payload(), "JUnit 5", "Com.Bad")

    def test_css_only_page_rejected(self):  # AC-09
        page = JAVA_PAGE.replace('page.getByLabel("Email")', 'page.locator("#email")') \
                        .replace("page.getByRole(AriaRole.BUTTON)", 'page.locator("button")')
        with self.assertRaises(MalformedLLMOutputError):
            llm.validate_java_pom(self._payload(page=page), "JUnit 5", self.PACKAGE)

    def test_thread_sleep_rejected(self):  # AC-09 / C-16
        test = JUNIT_TEST.replace("// arrange, act, assert",
                                  "try { Thread.sleep(500); } catch (Exception e) {}")
        with self.assertRaises(MalformedLLMOutputError) as ctx:
            llm.validate_java_pom(self._payload(test=test), "JUnit 5", self.PACKAGE)
        self.assertIn("Thread.sleep", ctx.exception.detail)

    def test_missing_test_annotation_rejected(self):
        test = JUNIT_TEST.replace("@Test", "")
        with self.assertRaises(MalformedLLMOutputError):
            llm.validate_java_pom(self._payload(test=test), "JUnit 5", self.PACKAGE)

    def test_wrong_class_name_rejected(self):
        page = JAVA_PAGE.replace("public class LoginPage", "public class LoginPageObject")
        with self.assertRaises(MalformedLLMOutputError):
            llm.validate_java_pom(self._payload(page=page), "JUnit 5", self.PACKAGE)

    def test_non_pascal_feature_rejected(self):
        with self.assertRaises(MalformedLLMOutputError):
            llm.validate_java_pom(self._payload(feature="login"), "JUnit 5", self.PACKAGE)
        with self.assertRaises(MalformedLLMOutputError):
            llm.validate_java_pom(self._payload(feature="User Login"), "JUnit 5", self.PACKAGE)

    def test_missing_sources_rejected(self):
        with self.assertRaises(MalformedLLMOutputError):
            llm.validate_java_pom({"feature_name": "Login"}, "JUnit 5", self.PACKAGE)

    # Rules 10 and 11: target site (FR-3.7, AC-28)

    def test_base_url_property_is_required(self):  # AC-28
        test = JUNIT_TEST.replace('System.getProperty("testforge.baseUrl", DEFAULT_BASE_URL)',
                                  "DEFAULT_BASE_URL")
        with self.assertRaises(MalformedLLMOutputError) as ctx:
            llm.validate_java_pom(self._payload(test=test), "JUnit 5", self.PACKAGE)
        self.assertIn("testforge.baseUrl", ctx.exception.detail)

    def test_default_base_url_must_be_the_declared_fallback(self):  # AC-28
        decl = 'private static final String DEFAULT_BASE_URL = "http://localhost:8080";'
        wrong_value = JUNIT_TEST.replace(decl, decl.replace("8080", "9999"))
        missing = JUNIT_TEST.replace(decl, "")
        for test in (wrong_value, missing):
            with self.subTest(test=test[:60]), self.assertRaises(MalformedLLMOutputError):
                llm.validate_java_pom(self._payload(test=test), "JUnit 5", self.PACKAGE)

    def test_hardcoded_url_in_page_rejected(self):  # AC-28, FR-3.7
        page = JAVA_PAGE.replace('emailInput.fill(email);',
                                 'page.navigate("https://shop.example.org/login");\n        emailInput.fill(email);')
        with self.assertRaises(MalformedLLMOutputError) as ctx:
            llm.validate_java_pom(self._payload(page=page), "JUnit 5", self.PACKAGE)
        self.assertIn("page_class_code must not hardcode a URL", ctx.exception.detail)

    def test_hardcoded_url_in_test_rejected(self):  # AC-28, FR-3.7
        test = JUNIT_TEST.replace("// arrange, act, assert",
                                  'String url = "https://shop.example.org";')
        with self.assertRaises(MalformedLLMOutputError) as ctx:
            llm.validate_java_pom(self._payload(test=test), "JUnit 5", self.PACKAGE)
        self.assertIn("test_class_code must not hardcode a URL", ctx.exception.detail)

    def test_url_in_comment_is_not_a_literal(self):  # AC-28: only quoted literals count
        test = JUNIT_TEST.replace("// arrange, act, assert",
                                  "// Target: https://shop.example.org (set by testforge.baseUrl)")
        out = llm.validate_java_pom(self._payload(test=test), "JUnit 5", self.PACKAGE)
        self.assertIn("https://shop.example.org", out["test_class_code"])


class GeneratorWrapperTests(unittest.TestCase):
    """T003: generate_manual_test_cases / generate_java_pom with a mocked client."""

    JAVA_PAYLOAD = {"feature_name": "Login", "page_class_code": JAVA_PAGE,
                    "test_class_code": JUNIT_TEST}

    def _messages(self, client):
        return client.chat.completions.create.call_args.kwargs["messages"]

    # ---- manual test cases -------------------------------------------------

    def test_manual_success_returns_cases_and_warnings(self):
        client = _client(_reply(json.dumps(MANUAL_PAYLOAD)))
        cases, warnings = llm.generate_manual_test_cases(
            client, model="vendor/model", story="Login story", acceptance_criteria="ac")
        self.assertEqual(len(cases), 4)
        self.assertEqual(warnings, [])
        messages = self._messages(client)
        self.assertIn("Boundary", messages[0]["content"])
        self.assertIn("<story>\nLogin story\n</story>", messages[1]["content"])
        self.assertEqual(client.chat.completions.create.call_args.kwargs["model"], "vendor/model")

    def test_manual_missing_category_warns(self):  # FR-2.3
        payload = {"test_cases": MANUAL_PAYLOAD["test_cases"][:1]}
        _, warnings = llm.generate_manual_test_cases(
            _client(_reply(json.dumps(payload))), model="m/x", story="s", acceptance_criteria="")
        self.assertTrue(warnings)

    def test_manual_blank_story_makes_no_call(self):  # AC-01
        client = _client(_reply(json.dumps(MANUAL_PAYLOAD)))
        with self.assertRaises(ValueError):
            llm.generate_manual_test_cases(client, model="m/x", story="  ", acceptance_criteria="ac")
        client.chat.completions.create.assert_not_called()

    def test_manual_malformed_reply_raises(self):  # AC-11
        client = _client(_reply("Sorry, I cannot do that."))
        with self.assertRaises(MalformedLLMOutputError) as ctx:
            llm.generate_manual_test_cases(client, model="m/x", story="s", acceptance_criteria="")
        self.assertIn("Sorry", ctx.exception.raw_output)

    def test_manual_schema_failure_raises(self):
        dup = {"test_cases": [MANUAL_PAYLOAD["test_cases"][0], MANUAL_PAYLOAD["test_cases"][0]]}
        with self.assertRaises(MalformedLLMOutputError):
            llm.generate_manual_test_cases(_client(_reply(json.dumps(dup))),
                                           model="m/x", story="s", acceptance_criteria="")

    def test_manual_429_propagates_as_api_error(self):  # AC-12
        client = _client(_status_error(RateLimitError, 429, "slow down"))
        with self.assertRaises(LLMAPIError) as ctx:
            llm.generate_manual_test_cases(client, model="m/x", story="s", acceptance_criteria="")
        self.assertEqual(ctx.exception.status_code, 429)

    # ---- java POM ----------------------------------------------------------

    def test_java_success_returns_three_keys_with_configured_package(self):  # AC-15
        client = _client(_reply(json.dumps(self.JAVA_PAYLOAD)))
        out = llm.generate_java_pom(client, model="m/x", story="s", acceptance_criteria="ac",
                                    framework="JUnit 5", java_package="com.acme.qa")
        self.assertEqual(set(out), {"feature_name", "page_class_code", "test_class_code"})
        self.assertTrue(out["page_class_code"].startswith("package com.acme.qa;"))
        self.assertTrue(out["test_class_code"].startswith("package com.acme.qa;"))

    def test_java_prompt_names_framework_and_package(self):
        client = _client(_reply(json.dumps(self.JAVA_PAYLOAD)))
        llm.generate_java_pom(client, model="m/x", story="s", acceptance_criteria="",
                              framework="JUnit 5", java_package="com.acme.qa")
        messages = self._messages(client)
        self.assertIn("package com.acme.qa;", messages[0]["content"])
        self.assertIn("Test framework for the Test class: JUnit 5", messages[1]["content"])

    def test_java_testng_success(self):
        payload = {"feature_name": "Login", "page_class_code": JAVA_PAGE,
                   "test_class_code": TESTNG_TEST}
        out = llm.generate_java_pom(_client(_reply(json.dumps(payload))), model="m/x",
                                    story="s", acceptance_criteria="", framework="TestNG",
                                    java_package=JavaPomValidationTests.PACKAGE)
        self.assertIn("org.testng.annotations.Test", out["test_class_code"])

    def test_java_invalid_package_makes_no_call(self):  # AC-16
        client = _client(_reply(json.dumps(self.JAVA_PAYLOAD)))
        with self.assertRaises(ValueError):
            llm.generate_java_pom(client, model="m/x", story="s", acceptance_criteria="",
                                  framework="JUnit 5", java_package="Com.Bad")
        client.chat.completions.create.assert_not_called()

    def test_java_blank_story_makes_no_call(self):  # AC-01
        client = _client(_reply(json.dumps(self.JAVA_PAYLOAD)))
        with self.assertRaises(ValueError):
            llm.generate_java_pom(client, model="m/x", story="", acceptance_criteria="",
                                  framework="JUnit 5", java_package="com.acme.qa")
        client.chat.completions.create.assert_not_called()

    def test_java_wrong_framework_output_raises(self):  # AC-06
        client = _client(_reply(json.dumps(self.JAVA_PAYLOAD)))
        with self.assertRaises(MalformedLLMOutputError):
            llm.generate_java_pom(client, model="m/x", story="s", acceptance_criteria="",
                                  framework="TestNG", java_package="com.acme.qa")

    def test_java_non_json_raises(self):  # AC-11
        with self.assertRaises(MalformedLLMOutputError):
            llm.generate_java_pom(_client(_reply("here is code")), model="m/x", story="s",
                                  acceptance_criteria="", framework="JUnit 5",
                                  java_package="com.acme.qa")

    def test_java_key_error_from_api_propagates(self):  # AC-10 path is handled upstream
        client = _client(_status_error(AuthenticationError, 401, "bad key"))
        with self.assertRaises(LLMAPIError) as ctx:
            llm.generate_java_pom(client, model="m/x", story="s", acceptance_criteria="",
                                  framework="JUnit 5", java_package="com.acme.qa")
        self.assertEqual(ctx.exception.status_code, 401)


if __name__ == "__main__":
    unittest.main()
