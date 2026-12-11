"""OpenRouter client, JSON model calls, response validation, and Java package handling.

Covers: FR-1.2, FR-1.5, FR-3.6, FR-4.1 to FR-4.3, C-05 to C-10, C-14, C-17.
Only this module creates the OpenAI client or calls OpenRouter (C-08).
"""

from __future__ import annotations

import json
import os
import re
from pathlib import Path
from typing import Any, Literal

from dotenv import load_dotenv
from openai import APIConnectionError, APIStatusError, OpenAI, OpenAIError

from prompts.test_prompts import (
    GENERATED_DEFAULT_BASE_URL,
    build_java_pom_prompt,
    build_manual_test_prompt,
)

# --------------------------------------------------------------------------- #
# Constants
# --------------------------------------------------------------------------- #

OPENROUTER_BASE_URL = "https://openrouter.ai/api/v1"
MODELS_ENDPOINT = f"{OPENROUTER_BASE_URL}/models"
APP_REFERER = "https://localhost"  # optional OpenRouter attribution header
APP_TITLE = "TestForge AI"  # optional OpenRouter attribution header
REQUEST_TIMEOUT_SECONDS = 120.0  # generating test suites can be slow

ENV_PATH = Path(__file__).resolve().parent.parent / ".env"
API_KEY_PLACEHOLDER = "your_key_here"  # value shipped in .env.example

# Curated candidates from spec FR-1.2 (Revision 2), in dropdown order.
CURATED_PRESET_MODELS: tuple[str, ...] = (
    "anthropic/claude-haiku-5.5",
    "anthropic/claude-sonnet-5.5",
    "anthropic/claude-opus-5.5",
    "google/gemini-4-neon",
    "deepseek/deepseek-v4.1-flash",
    "nvidia/nemotron-3-ultra:free",
)

# Verified 2026-12-09. Catalogue check: GET /api/v1/models (476 models). Every
# curated slug except nvidia/nemotron-3-ultra:free appears there with
# "response_format" in supported_parameters. Nemotron is not in the catalogue
# (nearest live slug: nvidia/nemotron-3-ultra-550b-a55b:free, which lacks
# response_format), so it is dropped, not substituted (spec §6, item 1).
# Workspace check (AC-17, Revision 6): a one-token test request per slug.
# Only anthropic/claude-sonnet-5.5 succeeded. The other three returned HTTP 404
# "Model blocked by guardrail ... set by your organization". They are kept in
# CURATED_PRESET_MODELS and can be re-added if the guardrail changes.
# Verified 2026-12-11 for anthropic/claude-haiku-5.5: it is in the catalogue with
# "response_format" in supported_parameters, and a one-token request returned
# finish_reason "stop". It is first, so it is the default selection.
DEFAULT_MODELS: tuple[str, ...] = (
    "anthropic/claude-haiku-5.5",
    "anthropic/claude-sonnet-5.5",
)

DEFAULT_TEMPERATURE: float = 0.2
MANUAL_CATEGORIES: tuple[str, ...] = ("Positive", "Negative", "Edge", "Boundary")
JAVA_PACKAGE_DEFAULT = "com.testforge.automation"

# Java 21 keywords and literals. A package segment equal to one of these
# would not compile.
JAVA_RESERVED_WORDS: frozenset[str] = frozenset(
    {
        "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char",
        "class", "const", "continue", "default", "do", "double", "else", "enum",
        "extends", "final", "finally", "float", "for", "goto", "if", "implements",
        "import", "instanceof", "int", "interface", "long", "native", "new",
        "package", "private", "protected", "public", "return", "short", "static",
        "strictfp", "super", "switch", "synchronized", "this", "throw", "throws",
        "transient", "try", "void", "volatile", "while", "true", "false", "null",
        "_",
    }
)

Framework = Literal["JUnit 5", "TestNG"]

_MODEL_ID_PATTERN = re.compile(r"[\w.\-]+/[\w.\-:]+")
_JAVA_PACKAGE_PATTERN = re.compile(r"[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)*")
_FEATURE_NAME_PATTERN = re.compile(r"[A-Z][A-Za-z0-9]*")
# Matches a full `package x.y.z;` line in Java source (multiline mode).
_PACKAGE_LINE = re.compile(r"^[ \t]*package[ \t]+[\w.]+[ \t]*;[ \t]*$", re.MULTILINE)
_PACKAGE_NAME_IN_SOURCE = re.compile(r"^[ \t]*package[ \t]+([\w.]+)[ \t]*;", re.MULTILINE)
_FENCED_BLOCK = re.compile(r"^\s*```[A-Za-z]*\s*\n?(.*?)\n?\s*```\s*$", re.DOTALL)
_FENCE_ANYWHERE = re.compile(r"```[A-Za-z]*\s*\n?(.*?)```", re.DOTALL)
_KEY_SHAPED = re.compile(r"sk-[A-Za-z0-9_\-]{8,}")
_MAX_REASON_CHARS = 300


# --------------------------------------------------------------------------- #
# Errors. str(exc) is always safe to show in the UI (C-07, FR-4.3).
# --------------------------------------------------------------------------- #


class LLMError(Exception):
    """Base class for errors raised by this module."""


class MissingAPIKeyError(LLMError):
    """OPENROUTER_API_KEY is unset, blank, or still the .env.example placeholder."""


class LLMAPIError(LLMError):
    """OpenRouter returned an HTTP error, or the request could not be sent."""

    def __init__(self, status_code: int | None, reason: str) -> None:
        self.status_code = status_code
        self.reason = reason
        super().__init__(_api_error_message(status_code, reason))


class MalformedLLMOutputError(LLMError):
    """Model output is not a JSON object, or fails schema validation (FR-4.2)."""

    def __init__(self, detail: str, raw_output: str = "") -> None:
        self.detail = detail  # developer-facing; never shown verbatim
        self.raw_output = raw_output
        super().__init__(
            "The model returned an unexpected response. "
            "Try again or choose a different model."
        )


def _api_error_message(status_code: int | None, reason: str) -> str:
    if status_code in (401, 403):
        return (
            f"OpenRouter rejected the API key (HTTP {status_code}). "
            "Check OPENROUTER_API_KEY in your .env file."
        )
    if status_code == 429:
        return "OpenRouter rate limit reached. Wait a moment and try again."
    if status_code is None:
        return (
            "Could not reach OpenRouter. Check your network connection and try again."
        )
    return f"OpenRouter request failed (HTTP {status_code}): {reason}"


# --------------------------------------------------------------------------- #
# API key and client
# --------------------------------------------------------------------------- #


def load_api_key() -> str:
    """Load the project .env file, then return OPENROUTER_API_KEY.

    Values already set in the process environment are not overridden.
    Raises MissingAPIKeyError if the key is unset, blank, or the placeholder.
    """
    load_dotenv(ENV_PATH)
    key = (os.getenv("OPENROUTER_API_KEY") or "").strip()
    if not key:
        raise MissingAPIKeyError(
            "OPENROUTER_API_KEY is not set. Add it to your .env file."
        )
    if key == API_KEY_PLACEHOLDER:
        raise MissingAPIKeyError(
            "OPENROUTER_API_KEY still has the placeholder value from .env.example. "
            "Replace it with your OpenRouter key in your .env file."
        )
    return key


def get_client(api_key: str) -> OpenAI:
    """Return an OpenAI SDK client pointed at OpenRouter (C-05)."""
    return OpenAI(
        base_url=OPENROUTER_BASE_URL,
        api_key=api_key,
        default_headers={"HTTP-Referer": APP_REFERER, "X-Title": APP_TITLE},
        timeout=REQUEST_TIMEOUT_SECONDS,
    )


# --------------------------------------------------------------------------- #
# Model selection
# --------------------------------------------------------------------------- #


def resolve_model(preset: str | None, custom_override: str | None) -> str:
    """Return the custom model ID if non-blank, otherwise the preset (FR-1.2).

    Raises ValueError if nothing was chosen or the result is not `provider/model`.
    """
    custom = (custom_override or "").strip()
    chosen = custom or (preset or "").strip()
    if not chosen:
        raise ValueError("Choose a model, or enter a custom model ID.")
    if not _MODEL_ID_PATTERN.fullmatch(chosen):
        raise ValueError(
            f"'{chosen}' is not a valid model ID. Use the provider/model format, "
            "for example anthropic/claude-sonnet-5.5."
        )
    return chosen


# --------------------------------------------------------------------------- #
# Java package (FR-1.5, FR-3.6, C-14)
# --------------------------------------------------------------------------- #


def validate_java_package(name: str) -> str:
    """Return the stripped package name, or raise ValueError (FR-1.5, AC-16)."""
    candidate = (name or "").strip()
    if not candidate:
        raise ValueError(
            "Enter a Java package name, for example com.testforge.automation."
        )
    if not _JAVA_PACKAGE_PATTERN.fullmatch(candidate):
        raise ValueError(
            f"'{candidate}' is not a valid Java package name. Use lowercase, "
            "dot-separated segments, for example com.testforge.automation."
        )
    for segment in candidate.split("."):
        if segment in JAVA_RESERVED_WORDS:
            raise ValueError(
                f"'{segment}' is a Java keyword and cannot be used in a package name."
            )
    return candidate


def apply_java_package(source: str, java_package: str) -> str:
    """Make the single package declaration in `source` equal `java_package`.

    The first `package ...;` line is replaced in place. Any later package lines
    are removed. If there is no package line, one is prepended (FR-3.6, AC-15).
    """
    declaration = f"package {java_package};"
    matches = list(_PACKAGE_LINE.finditer(source))
    if not matches:
        return f"{declaration}\n\n{source.lstrip()}"
    first = matches[0]
    head = source[: first.start()] + declaration
    tail = _PACKAGE_LINE.sub("", source[first.end():])
    return head + tail


# --------------------------------------------------------------------------- #
# Response parsing
# --------------------------------------------------------------------------- #


def strip_code_fences(text: str) -> str:
    """Return the body of a markdown code fence, or the trimmed text if none.

    Handles a response that is entirely fenced, plus a fenced block after
    some prose.
    """
    stripped = text.strip()
    whole = _FENCED_BLOCK.match(stripped)
    if whole:
        return whole.group(1).strip()
    anywhere = _FENCE_ANYWHERE.search(stripped)
    if anywhere:
        return anywhere.group(1).strip()
    return stripped


def parse_json_object(raw: str | None) -> dict[str, Any]:
    """Parse model output as a JSON object (FR-4.2, C-10).

    Accidental markdown fences are removed first. Raises MalformedLLMOutputError
    if the content is empty, not JSON, or not a JSON object.
    """
    text = raw or ""
    if not text.strip():
        raise MalformedLLMOutputError("empty response", text)
    try:
        data = json.loads(strip_code_fences(text))
    except json.JSONDecodeError as exc:
        raise MalformedLLMOutputError(f"not valid JSON: {exc.msg}", text) from exc
    if not isinstance(data, dict):
        raise MalformedLLMOutputError("top-level JSON value is not an object", text)
    return data


# --------------------------------------------------------------------------- #
# Model call
# --------------------------------------------------------------------------- #


def _redact(text: str, api_key: str | None) -> str:
    """Remove the API key and key-shaped tokens from text before it is shown."""
    cleaned = text
    if api_key:
        cleaned = cleaned.replace(api_key, "[REDACTED]")
    cleaned = _KEY_SHAPED.sub("[REDACTED]", cleaned)
    return cleaned[:_MAX_REASON_CHARS]


def _map_api_error(exc: OpenAIError, api_key: str | None) -> LLMAPIError:
    if isinstance(exc, APIConnectionError):
        return LLMAPIError(None, "connection failed")
    if isinstance(exc, APIStatusError):
        reason = _redact(str(exc.message or ""), api_key) or "no details returned"
        return LLMAPIError(exc.status_code, reason)
    return LLMAPIError(None, _redact(str(exc), api_key) or "unknown error")


def _create(client: OpenAI, *, model: str, messages: list[dict], temperature: float,
            json_mode: bool) -> Any:
    kwargs: dict[str, Any] = {
        "model": model,
        "messages": messages,
        "temperature": temperature,
    }
    if json_mode:
        kwargs["response_format"] = {"type": "json_object"}
    return client.chat.completions.create(**kwargs)


def chat_json(
    client: OpenAI,
    *,
    model: str,
    system_prompt: str,
    user_prompt: str,
    temperature: float = DEFAULT_TEMPERATURE,
) -> dict[str, Any]:
    """Call the model and return its reply parsed as a JSON object.

    Requests JSON mode first. If OpenRouter returns HTTP 400, retries once
    without response_format, relying on the prompt's JSON-only instruction.
    Errors are mapped to LLMAPIError. Unparseable output raises
    MalformedLLMOutputError.
    """
    messages = [
        {"role": "system", "content": system_prompt},
        {"role": "user", "content": user_prompt},
    ]
    api_key = getattr(client, "api_key", None)
    try:
        try:
            response = _create(client, model=model, messages=messages,
                               temperature=temperature, json_mode=True)
        except APIStatusError as exc:
            if exc.status_code != 400:
                raise
            response = _create(client, model=model, messages=messages,
                               temperature=temperature, json_mode=False)
    except OpenAIError as exc:
        raise _map_api_error(exc, api_key) from exc

    try:
        content = response.choices[0].message.content
    except (AttributeError, IndexError, TypeError) as exc:
        raise MalformedLLMOutputError("response has no message content") from exc
    return parse_json_object(content)


# --------------------------------------------------------------------------- #
# Schema validation (plan §5.1, §5.2)
# --------------------------------------------------------------------------- #

_CASE_KEYS = ("test_id", "category", "title", "preconditions", "steps", "expected_result")
_CATEGORY_BY_LOWER = {c.lower(): c for c in MANUAL_CATEGORIES}


def _raw_of(payload: Any) -> str:
    try:
        return json.dumps(payload, indent=2, ensure_ascii=False)[:4000]
    except (TypeError, ValueError):
        return repr(payload)[:4000]


def validate_manual_test_cases(payload: dict[str, Any]) -> tuple[list[dict], list[str]]:
    """Check the manual-test schema (plan §5.1). Returns (cases, warnings).

    Extra keys are dropped. A category with no cases yields a warning, not an
    error (FR-2.3). Raises MalformedLLMOutputError on any other violation.
    """
    def fail(detail: str) -> MalformedLLMOutputError:
        return MalformedLLMOutputError(detail, _raw_of(payload))

    cases_in = payload.get("test_cases") if isinstance(payload, dict) else None
    if not isinstance(cases_in, list) or not cases_in:
        raise fail("'test_cases' must be a non-empty list")

    cases: list[dict] = []
    seen_ids: set[str] = set()
    for index, raw_case in enumerate(cases_in, start=1):
        if not isinstance(raw_case, dict):
            raise fail(f"case {index} is not an object")
        missing = [k for k in _CASE_KEYS if k not in raw_case]
        if missing:
            raise fail(f"case {index} is missing {', '.join(missing)}")

        test_id = _non_empty_str(raw_case["test_id"], f"case {index} test_id", fail)
        if test_id in seen_ids:
            raise fail(f"duplicate test_id '{test_id}'")
        seen_ids.add(test_id)

        category_raw = _non_empty_str(raw_case["category"], f"case {index} category", fail)
        category = _CATEGORY_BY_LOWER.get(category_raw.lower())
        if category is None:
            raise fail(f"case {index} has unknown category '{category_raw}'")

        steps_raw = raw_case["steps"]
        if not isinstance(steps_raw, list) or not steps_raw:
            raise fail(f"case {index} steps must be a non-empty list")
        steps = [_non_empty_str(s, f"case {index} step", fail) for s in steps_raw]

        cases.append({
            "test_id": test_id,
            "category": category,
            "title": _non_empty_str(raw_case["title"], f"case {index} title", fail),
            "preconditions": _non_empty_str(
                raw_case["preconditions"], f"case {index} preconditions", fail),
            "steps": steps,
            "expected_result": _non_empty_str(
                raw_case["expected_result"], f"case {index} expected_result", fail),
        })

    present = {c["category"] for c in cases}
    absent = [c for c in MANUAL_CATEGORIES if c not in present]
    warnings = []
    if absent:
        warnings.append(f"No test cases were generated for: {', '.join(absent)}.")
    return cases, warnings


def _non_empty_str(value: Any, label: str, fail) -> str:
    if not isinstance(value, str) or not value.strip():
        raise fail(f"{label} must be a non-empty string")
    return value.strip()


def validate_java_pom(payload: dict[str, Any], framework: Framework,
                      java_package: str) -> dict[str, str]:
    """Check the Java POM schema (plan §5.2) and normalize the package line.

    Returns {"feature_name", "page_class_code", "test_class_code"}, where both sources
    declare exactly `java_package`. Raises MalformedLLMOutputError on failure.
    """
    def fail(detail: str) -> MalformedLLMOutputError:
        return MalformedLLMOutputError(detail, _raw_of(payload))

    package = validate_java_package(java_package)  # raises ValueError if bad

    if not isinstance(payload, dict):
        raise fail("response is not an object")
    feature = payload.get("feature_name")
    if not isinstance(feature, str) or not _FEATURE_NAME_PATTERN.fullmatch(feature):
        raise fail("feature_name must be PascalCase with letters and digits only")
    page_src = payload.get("page_class_code")
    test_src = payload.get("test_class_code")
    if not isinstance(page_src, str) or not page_src.strip():
        raise fail("page_class_code must be a non-empty string")
    if not isinstance(test_src, str) or not test_src.strip():
        raise fail("test_class_code must be a non-empty string")

    # Rule 4: correct the package declaration (C-14, FR-3.6).
    page_src = apply_java_package(page_src, package)
    test_src = apply_java_package(test_src, package)
    for label, src in (("page_class_code", page_src), ("test_class_code", test_src)):
        declared = _PACKAGE_NAME_IN_SOURCE.findall(src)
        if declared != [package]:
            raise fail(f"{label} must declare exactly one package, {package}")

    # Rules 2 and 3: expected class names.
    if not re.search(rf"public\s+class\s+{feature}Page\b", page_src):
        raise fail(f"page_class_code must declare 'public class {feature}Page'")
    if not re.search(rf"public\s+class\s+{feature}Test\b", test_src):
        raise fail(f"test_class_code must declare 'public class {feature}Test'")

    # Rule 5: modern Locator APIs in the Page class (C-12).
    if not re.search(r"getBy(Role|Label|TestId)\(", page_src):
        raise fail("page_class_code must use getByRole, getByLabel, or getByTestId")

    # Rule 6: no fixed waits (C-16).
    if "Thread.sleep" in page_src or "Thread.sleep" in test_src:
        raise fail("generated Java must not use Thread.sleep")

    # Rule 7: test methods (C-11).
    if "@Test" not in test_src:
        raise fail("test_class_code must contain at least one @Test method")

    # Rule 8: the chosen framework only (C-15).
    if framework == "JUnit 5":
        if "import org.junit.jupiter.api.Test;" not in test_src or "org.testng" in test_src:
            raise fail("JUnit 5 selected: test_class_code must import org.junit.jupiter.api.Test and no TestNG")
    elif framework == "TestNG":
        if "import org.testng.annotations.Test;" not in test_src or "org.junit" in test_src:
            raise fail("TestNG selected: test_class_code must import org.testng.annotations.Test and no JUnit")
    else:
        raise ValueError(f"Unknown framework: {framework!r}")

    # Rules 10 and 11: target site (FR-3.7, AC-28). The Test class reads the site root from the
    # system property. Its one DEFAULT_BASE_URL declaration is the only URL literal allowed.
    if not re.search(r'System\.getProperty\(\s*"testforge\.baseUrl"', test_src):
        raise fail('test_class_code must read the site with System.getProperty("testforge.baseUrl", ...)')
    default_decl = re.compile(
        rf'DEFAULT_BASE_URL\s*=\s*"{re.escape(GENERATED_DEFAULT_BASE_URL)}"\s*;'
    )
    if len(default_decl.findall(test_src)) != 1:
        raise fail(f'test_class_code must declare DEFAULT_BASE_URL = "{GENERATED_DEFAULT_BASE_URL}" once')
    for label, src in (("page_class_code", page_src),
                       ("test_class_code", default_decl.sub("", test_src))):
        if re.search(r'"https?://', src):
            raise fail(f"{label} must not hardcode a URL; read the site from testforge.baseUrl")

    return {"feature_name": feature, "page_class_code": page_src, "test_class_code": test_src}


# --------------------------------------------------------------------------- #
# Generators: prompts -> model call -> validation (C-17, C-10)
# --------------------------------------------------------------------------- #


def generate_manual_test_cases(
    client: OpenAI, *, model: str, story: str, acceptance_criteria: str
) -> tuple[list[dict], list[str]]:
    """Generate and validate manual test cases. Returns (test_cases, warnings).

    Raises ValueError for a blank story (before any network call, AC-01),
    LLMAPIError for OpenRouter failures, and MalformedLLMOutputError for bad output.
    """
    system_prompt, user_prompt = build_manual_test_prompt(story, acceptance_criteria)
    payload = chat_json(client, model=model, system_prompt=system_prompt,
                        user_prompt=user_prompt)
    return validate_manual_test_cases(payload)


def generate_java_pom(
    client: OpenAI,
    *,
    model: str,
    story: str,
    acceptance_criteria: str,
    framework: Framework,
    java_package: str,
) -> dict[str, str]:
    """Generate and validate the Java POM pair.

    Returns {"feature_name", "page_class_code", "test_class_code"}, where both
    code strings declare exactly `java_package`.

    The package is validated before any network call (AC-16). Raises ValueError
    for a blank story or an invalid package, LLMAPIError for OpenRouter failures,
    and MalformedLLMOutputError for output that fails validation.
    """
    package = validate_java_package(java_package)  # ValueError before any call
    system_prompt, user_prompt = build_java_pom_prompt(
        story, acceptance_criteria, framework, package)
    payload = chat_json(client, model=model, system_prompt=system_prompt,
                        user_prompt=user_prompt)
    return validate_java_pom(payload, framework, package)
