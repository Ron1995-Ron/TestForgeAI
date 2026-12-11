"""HTTP client for spring-backend (B-061, FR-036, C-24, C-28, C-30).

The Streamlit app reaches the RAG and agent backend only through this module. It uses the standard library
(urllib), so it adds no dependency. It never reads OPENROUTER_API_KEY and never imports os or dotenv (C-30).

Every public function returns either a typed result or a BackendFailure. None of them raises for a backend
error, a timeout, or an unreachable backend, so the UI can show an alert and keep running (C-24). Error text is
a fixed message per code, never the server's raw text, so no provider text or stack trace reaches the page.
"""

from __future__ import annotations

import json
import urllib.error
import urllib.parse
import urllib.request
import uuid
from dataclasses import dataclass, field
from typing import BinaryIO

BACKEND_URL = "http://127.0.0.1:8090"   # C-37: the backend binds loopback only
DEFAULT_TIMEOUT_SECONDS = 60            # ingest and search
CHAT_TIMEOUT_SECONDS = 130              # the backend deadline is 120 s; the client waits a little longer

# One fixed message for each ErrorResponse.code in contracts/backend-api.yaml.
ERROR_MESSAGES: dict[str, str] = {
    "INVALID_REQUEST": "The request was not valid. Check the fields and try again.",
    "UNSUPPORTED_FILE": "Only Markdown (.md), plain text (.txt), and PDF (.pdf) files can be ingested.",
    "EMPTY_DOCUMENT": "The document is empty.",
    "FILE_TOO_LARGE": "The document is larger than 10 MB.",
    "NO_EXTRACTABLE_TEXT": "No text could be read from this file.",
    "KB_MODEL_MISMATCH": ("The knowledge base was built with a different embedding model. "
                          "Rebuild it before you ingest or search."),
    "EMBEDDING_UNAVAILABLE": "The embedding service is unavailable. Nothing was stored. Try again later.",
    "HOST_NOT_ALLOWED": "The target host is not on the allowlist. No request was sent.",
    "VALIDATION_FAILED": "The generated tests did not pass validation. Try a clearer request or a simpler page.",
    "KEY_MISSING": ("The OpenRouter API key is not set. Add OPENROUTER_API_KEY to the environment or .env, "
                    "then restart the backend."),
    "MODEL_UNAVAILABLE": "The chat model is unavailable. Try again later.",
    "RUN_TIMEOUT": "The request did not finish within the time limit. Try a simpler question or page.",
    "TOOLCHAIN_MISSING": "Maven or Java was not found on the backend machine.",
    "INTERNAL_ERROR": "The backend hit an internal error. Check the backend log.",
}

# Failures that happen before or outside an ErrorResponse.
TRANSPORT_MESSAGES: dict[str, str] = {
    "BACKEND_UNREACHABLE": ("The backend is not running or cannot be reached at 127.0.0.1:8090. "
                            "Start it and try again."),
    "BACKEND_TIMEOUT": "The backend did not answer in time. Try again.",
    "BAD_RESPONSE": "The backend sent a response this app does not understand.",
}


@dataclass(frozen=True)
class BackendFailure:
    """An alert value. code is an ErrorResponse code or a transport code; message is fixed text."""
    code: str
    message: str
    allowed_hosts: tuple[str, ...] = ()


@dataclass(frozen=True)
class IngestResult:
    source: str
    doc_type: str
    piece_count: int
    added: int
    unchanged: int
    removed: int
    embedding_model: str


@dataclass(frozen=True)
class SearchHit:
    piece_id: str
    source: str
    title: str
    position: int
    text: str
    score: float


@dataclass(frozen=True)
class SearchResult:
    query: str
    k: int
    hits: tuple[SearchHit, ...]


@dataclass(frozen=True)
class Citation:
    source: str
    title: str
    position: int
    piece_id: str


@dataclass(frozen=True)
class ToolCall:
    tool: str
    arguments_summary: str
    outcome: str


@dataclass(frozen=True)
class GeneratedSuite:
    feature_name: str
    framework: str
    java_package: str
    page_source: str
    test_source: str


@dataclass(frozen=True)
class TestCase:
    class_name: str
    name: str
    status: str
    message: str


@dataclass(frozen=True)
class RunSummary:
    outcome: str
    reason: str | None
    tests: tuple[TestCase, ...]
    output: str
    duration_ms: int
    workspace_removed: bool


@dataclass(frozen=True)
class ChatResult:
    mode: str
    answer: str
    abstained: bool
    sources: tuple[Citation, ...]
    tool_calls: tuple[ToolCall, ...] = field(default_factory=tuple)
    generated: GeneratedSuite | None = None
    run: RunSummary | None = None


class _BadResponse(Exception):
    """Raised inside the parsers when a 200 body does not have the contract's shape."""


def _open(request: urllib.request.Request, timeout: float):
    """The one place that performs HTTP. Tests replace this function."""
    return urllib.request.urlopen(request, timeout=timeout)


def _safe_name(value: str, limit: int) -> str:
    """Remove characters that could end a header value or a quoted parameter."""
    cleaned = "".join(ch for ch in value if ch not in '"\r\n\\')
    return cleaned[:limit]


def _failure_for_code(code: str, allowed_hosts: tuple[str, ...] = ()) -> BackendFailure:
    if code in ERROR_MESSAGES:
        return BackendFailure(code, ERROR_MESSAGES[code], allowed_hosts)
    return BackendFailure("INTERNAL_ERROR", ERROR_MESSAGES["INTERNAL_ERROR"])


def _transport_failure(code: str) -> BackendFailure:
    return BackendFailure(code, TRANSPORT_MESSAGES[code])


def _call(request: urllib.request.Request, timeout: float, parse):
    """Send one request. Return parse(json_body) on success, or a BackendFailure. Never raises."""
    try:
        with _open(request, timeout=timeout) as response:
            raw = response.read()
    except urllib.error.HTTPError as exc:
        return _error_failure(exc)
    except TimeoutError:
        return _transport_failure("BACKEND_TIMEOUT")
    except urllib.error.URLError as exc:
        if isinstance(exc.reason, TimeoutError):
            return _transport_failure("BACKEND_TIMEOUT")
        return _transport_failure("BACKEND_UNREACHABLE")
    except OSError:
        return _transport_failure("BACKEND_UNREACHABLE")
    try:
        body = json.loads(raw)
        return parse(body)
    except (ValueError, TypeError, KeyError, AttributeError, _BadResponse):
        return _transport_failure("BAD_RESPONSE")


def _error_failure(exc: urllib.error.HTTPError) -> BackendFailure:
    try:
        body = json.loads(exc.read())
    except (ValueError, OSError):
        return _failure_for_code("INTERNAL_ERROR")
    if not isinstance(body, dict):
        return _failure_for_code("INTERNAL_ERROR")
    hosts = body.get("allowedHosts") or []
    allowed = tuple(str(host) for host in hosts) if isinstance(hosts, list) else ()
    return _failure_for_code(str(body.get("code", "")), allowed)


def _multipart(fields: dict[str, str], file_name: str, data: bytes) -> tuple[bytes, str]:
    boundary = uuid.uuid4().hex
    parts: list[bytes] = []
    for name, value in fields.items():
        parts.append(
            f'--{boundary}\r\nContent-Disposition: form-data; name="{name}"\r\n\r\n{value}\r\n'.encode("utf-8"))
    parts.append(
        (f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{file_name}"\r\n'
         "Content-Type: application/octet-stream\r\n\r\n").encode("utf-8")
        + data + b"\r\n")
    parts.append(f"--{boundary}--\r\n".encode("utf-8"))
    return b"".join(parts), f"multipart/form-data; boundary={boundary}"


def ingest_document(file_name: str, data: bytes | BinaryIO, source_name: str | None = None, doc_type: str = "OTHER",
                    *, base_url: str = BACKEND_URL) -> IngestResult | BackendFailure:
    """POST /api/ingest with one file. data is bytes or a binary file (an upload). Returns counts or a failure."""
    if hasattr(data, "read"):
        data = data.read()
    fields = {"docType": doc_type}
    if source_name:
        fields["sourceName"] = _safe_name(source_name, 200)
    body, content_type = _multipart(fields, _safe_name(file_name, 200) or "document", data)
    request = urllib.request.Request(f"{base_url}/api/ingest", data=body, method="POST")
    request.add_header("Content-Type", content_type)

    def parse(payload: dict) -> IngestResult:
        try:
            return IngestResult(
                source=str(payload["source"]), doc_type=str(payload["docType"]),
                piece_count=int(payload["pieceCount"]), added=int(payload["added"]),
                unchanged=int(payload["unchanged"]), removed=int(payload["removed"]),
                embedding_model=str(payload["embeddingModel"]))
        except (KeyError, TypeError, ValueError) as exc:
            raise _BadResponse() from exc

    return _call(request, DEFAULT_TIMEOUT_SECONDS, parse)


def search(query: str, k: int = 5, *, base_url: str = BACKEND_URL) -> SearchResult | BackendFailure:
    """GET /api/search. Returns the ranked hits or a failure. An empty list is a valid result."""
    url = f"{base_url}/api/search?{urllib.parse.urlencode({'q': query, 'k': k})}"
    request = urllib.request.Request(url, method="GET")

    def parse(payload: dict) -> SearchResult:
        try:
            hits = tuple(SearchHit(
                piece_id=str(item["pieceId"]), source=str(item["source"]), title=str(item["title"]),
                position=int(item["position"]), text=str(item["text"]), score=float(item["score"]))
                for item in payload["results"])
            return SearchResult(query=str(payload["query"]), k=int(payload["k"]), hits=hits)
        except (KeyError, TypeError, ValueError) as exc:
            raise _BadResponse() from exc

    return _call(request, DEFAULT_TIMEOUT_SECONDS, parse)


def chat(message: str, *, mode: str = "ANSWER", target_url: str | None = None, framework: str | None = None,
         feature_name: str | None = None, java_package: str | None = None,
         base_url: str = BACKEND_URL) -> ChatResult | BackendFailure:
    """POST /api/chat in ANSWER or TEST_GENERATION mode. Only the fields that are set are sent."""
    payload: dict[str, str] = {"message": message, "mode": mode}
    optional = {"targetUrl": target_url, "framework": framework,
                "featureName": feature_name, "javaPackage": java_package}
    payload.update({key: value for key, value in optional.items() if value})
    request = urllib.request.Request(
        f"{base_url}/api/chat", data=json.dumps(payload).encode("utf-8"), method="POST")
    request.add_header("Content-Type", "application/json")
    return _call(request, CHAT_TIMEOUT_SECONDS, _parse_chat)


def _parse_chat(payload: dict) -> ChatResult:
    try:
        sources = tuple(Citation(source=str(item["source"]), title=str(item["title"]),
                                 position=int(item["position"]), piece_id=str(item["pieceId"]))
                        for item in payload["sources"])
        calls = tuple(ToolCall(tool=str(item["tool"]), arguments_summary=str(item["argumentsSummary"]),
                               outcome=str(item["outcome"])) for item in payload["toolCalls"])
        generated = None
        if payload.get("generatedTests") is not None:
            suite = payload["generatedTests"]
            generated = GeneratedSuite(feature_name=str(suite["featureName"]), framework=str(suite["framework"]),
                                       java_package=str(suite["javaPackage"]),
                                       page_source=str(suite["pageSource"]), test_source=str(suite["testSource"]))
        run = None
        if payload.get("testRun") is not None:
            raw = payload["testRun"]
            reason = raw.get("reason")
            run = RunSummary(
                outcome=str(raw["outcome"]), reason=None if reason is None else str(reason),
                tests=tuple(TestCase(class_name=str(t["className"]), name=str(t["name"]),
                                     status=str(t["status"]), message=str(t.get("message", "")))
                            for t in raw["tests"]),
                output=str(raw["output"]), duration_ms=int(raw["durationMs"]),
                workspace_removed=bool(raw["workspaceRemoved"]))
        return ChatResult(mode=str(payload["mode"]), answer=str(payload["answer"]),
                          abstained=bool(payload["abstained"]), sources=sources, tool_calls=calls,
                          generated=generated, run=run)
    except (KeyError, TypeError, ValueError) as exc:
        raise _BadResponse() from exc
