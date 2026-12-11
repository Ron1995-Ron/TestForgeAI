"""Offline checks for services/backend_client.py (B-059, FR-036, C-24, C-30, C-38).

No socket is opened. The client's single HTTP function, backend_client._open, is replaced with a fake that
returns a canned body or raises the exception a real request would raise.
"""

import ast
import io
import json
import unittest
import urllib.error
from pathlib import Path
from unittest.mock import patch

from services import backend_client as bc

ROOT = Path(__file__).resolve().parent.parent
CLIENT_SOURCE = ROOT / "services" / "backend_client.py"

INGEST_OK = {
    "source": "login-spec.md", "docType": "QA_SPECIFICATION", "pieceCount": 4, "added": 4,
    "unchanged": 0, "removed": 0, "embeddingModel": "openai/text-embedding-3-small",
}
SEARCH_OK = {
    "query": "lock account", "k": 5,
    "results": [{
        "pieceId": "8f3c2a1e-0000-4000-8000-000000000001", "source": "login-spec.md",
        "title": "Login spec", "position": 2, "text": "Five failed attempts lock the account.",
        "score": 0.71,
    }],
}
CHAT_ANSWER_OK = {
    "mode": "ANSWER", "answer": "Five failed attempts lock the account.", "abstained": False,
    "sources": [{"source": "login-spec.md", "title": "Login spec", "position": 2,
                 "pieceId": "8f3c2a1e-0000-4000-8000-000000000001"}],
    "toolCalls": [],
}
CHAT_GENERATE_OK = {
    "mode": "TEST_GENERATION", "answer": "Generated and ran.", "abstained": False,
    "sources": [], "toolCalls": [{"tool": "inspectDom", "argumentsSummary": "url=http://127.0.0.1:8092/login.html",
                                  "outcome": "OK"}],
    "generatedTests": {"featureName": "Login", "framework": "JUNIT5",
                       "javaPackage": "com.testforge.automation",
                       "pageSource": "package com.testforge.automation;\n",
                       "testSource": "package com.testforge.automation;\n"},
    "testRun": {"outcome": "PASSED", "reason": None,
                "tests": [{"className": "LoginTest", "name": "signs in", "status": "PASS", "message": ""}],
                "output": "BUILD SUCCESS", "durationMs": 1200, "workspaceRemoved": True},
}

# Every ErrorResponse.code in specs/001-spring-rag-agent/contracts/backend-api.yaml.
CONTRACT_CODES = [
    "INVALID_REQUEST", "UNSUPPORTED_FILE", "EMPTY_DOCUMENT", "FILE_TOO_LARGE", "NO_EXTRACTABLE_TEXT",
    "KB_MODEL_MISMATCH", "EMBEDDING_UNAVAILABLE", "HOST_NOT_ALLOWED", "VALIDATION_FAILED", "KEY_MISSING",
    "MODEL_UNAVAILABLE", "RUN_TIMEOUT", "TOOLCHAIN_MISSING", "INTERNAL_ERROR",
]


class FakeResponse:
    def __init__(self, body: dict | bytes, status: int = 200):
        self._body = body if isinstance(body, bytes) else json.dumps(body).encode("utf-8")
        self.status = status

    def read(self) -> bytes:
        return self._body

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False


def http_error(status: int, body: dict | bytes) -> urllib.error.HTTPError:
    raw = body if isinstance(body, bytes) else json.dumps(body).encode("utf-8")
    return urllib.error.HTTPError("http://127.0.0.1:8090/api", status, "error", None, io.BytesIO(raw))


class BackendClientTests(unittest.TestCase):

    def fake_open(self, reply):
        """Patch _open to return reply (a response or an exception to raise). Returns the mock."""
        def _side_effect(request, timeout):
            if isinstance(reply, BaseException):
                raise reply
            return reply
        return patch.object(bc, "_open", side_effect=_side_effect)

    # ---- 200 responses map to typed results --------------------------------------------------

    def test_ingest_200_maps_to_typed_result_and_sends_multipart(self):
        with self.fake_open(FakeResponse(INGEST_OK)) as opened:
            result = bc.ingest_document("login-spec.md", b"# Login\n- lock after five attempts\n",
                                        source_name="Login-Spec", doc_type="QA_SPECIFICATION")
        self.assertIsInstance(result, bc.IngestResult)
        self.assertEqual(result.piece_count, 4)
        self.assertEqual(result.added, 4)
        self.assertEqual(result.doc_type, "QA_SPECIFICATION")
        request = opened.call_args.args[0]
        self.assertTrue(request.full_url.endswith("/api/ingest"))
        self.assertTrue(request.get_header("Content-type").startswith("multipart/form-data; boundary="))
        body = request.data
        self.assertIn(b'name="file"; filename="login-spec.md"', body)
        self.assertIn(b"# Login\n- lock after five attempts\n", body)
        self.assertIn(b'name="sourceName"', body)
        self.assertIn(b"Login-Spec", body)
        self.assertIn(b'name="docType"', body)
        self.assertIn(b"QA_SPECIFICATION", body)

    def test_ingest_accepts_a_file_like_upload_and_sends_its_bytes(self):
        upload = io.BytesIO(b"# Orders\n- list orders\n")
        with self.fake_open(FakeResponse(INGEST_OK)) as opened:
            result = bc.ingest_document("orders.md", upload)
        self.assertIsInstance(result, bc.IngestResult)
        self.assertIn(b"# Orders\n- list orders\n", opened.call_args.args[0].data)

    def test_search_200_maps_to_typed_hits_and_sends_query_and_k(self):
        with self.fake_open(FakeResponse(SEARCH_OK)) as opened:
            result = bc.search("lock account", k=5)
        self.assertIsInstance(result, bc.SearchResult)
        self.assertEqual(result.hits[0].source, "login-spec.md")
        self.assertAlmostEqual(result.hits[0].score, 0.71)
        url = opened.call_args.args[0].full_url
        self.assertIn("/api/search?", url)
        self.assertIn("q=lock+account", url)
        self.assertIn("k=5", url)

    def test_chat_answer_200_maps_to_typed_result_and_sends_answer_mode(self):
        with self.fake_open(FakeResponse(CHAT_ANSWER_OK)) as opened:
            result = bc.chat("How many failed attempts lock the account?")
        self.assertIsInstance(result, bc.ChatResult)
        self.assertFalse(result.abstained)
        self.assertEqual(result.sources[0].piece_id, "8f3c2a1e-0000-4000-8000-000000000001")
        sent = json.loads(opened.call_args.args[0].data)
        self.assertEqual(sent, {"message": "How many failed attempts lock the account?", "mode": "ANSWER"})

    def test_chat_generate_200_maps_suite_and_run_and_sends_target_fields(self):
        with self.fake_open(FakeResponse(CHAT_GENERATE_OK)) as opened:
            result = bc.chat("Test the login form", mode="TEST_GENERATION",
                             target_url="http://127.0.0.1:8092/login.html", framework="JUNIT5",
                             feature_name="login", java_package="com.testforge.automation")
        self.assertIsInstance(result, bc.ChatResult)
        self.assertEqual(result.generated.feature_name, "Login")
        self.assertEqual(result.run.outcome, "PASSED")
        self.assertIsNone(result.run.reason)
        self.assertEqual(result.run.tests[0].status, "PASS")
        self.assertEqual(result.tool_calls[0].outcome, "OK")
        sent = json.loads(opened.call_args.args[0].data)
        self.assertEqual(sent["mode"], "TEST_GENERATION")
        self.assertEqual(sent["targetUrl"], "http://127.0.0.1:8092/login.html")
        self.assertEqual(sent["featureName"], "login")
        self.assertEqual(sent["framework"], "JUNIT5")
        self.assertEqual(sent["javaPackage"], "com.testforge.automation")

    def test_chat_uses_the_130_second_timeout(self):
        with self.fake_open(FakeResponse(CHAT_ANSWER_OK)) as opened:
            bc.chat("question")
        self.assertEqual(opened.call_args.kwargs["timeout"], 130)

    # ---- every error code maps to a fixed, safe message --------------------------------------

    def test_every_contract_error_code_has_a_fixed_message(self):
        self.assertEqual(set(bc.ERROR_MESSAGES), set(CONTRACT_CODES))
        for code in CONTRACT_CODES:
            self.assertTrue(bc.ERROR_MESSAGES[code].strip(), code)

    def test_error_responses_map_to_failures_with_fixed_messages_not_server_text(self):
        for code in CONTRACT_CODES:
            status = 503
            body = {"code": code, "message": "raw provider text sk-or-secret stack trace"}
            with self.subTest(code=code), self.fake_open(http_error(status, body)):
                failure = bc.search("anything")
            self.assertIsInstance(failure, bc.BackendFailure)
            self.assertEqual(failure.code, code)
            self.assertEqual(failure.message, bc.ERROR_MESSAGES[code])
            self.assertNotIn("sk-or-secret", failure.message)

    def test_host_not_allowed_keeps_the_allowed_hosts(self):
        body = {"code": "HOST_NOT_ALLOWED", "message": "refused", "allowedHosts": ["localhost", "127.0.0.1"]}
        with self.fake_open(http_error(403, body)):
            failure = bc.chat("x", mode="TEST_GENERATION", target_url="https://example.com/")
        self.assertEqual(failure.code, "HOST_NOT_ALLOWED")
        self.assertEqual(failure.allowed_hosts, ("localhost", "127.0.0.1"))

    def test_non_json_error_body_maps_to_internal_error(self):
        with self.fake_open(http_error(500, b"<html>Whitelabel Error Page</html>")):
            failure = bc.search("anything")
        self.assertEqual(failure.code, "INTERNAL_ERROR")

    def test_malformed_success_body_maps_to_bad_response(self):
        with self.fake_open(FakeResponse(b"not json")):
            failure = bc.search("anything")
        self.assertIsInstance(failure, bc.BackendFailure)
        self.assertEqual(failure.code, "BAD_RESPONSE")

    # ---- transport failures produce alerts, never exceptions (C-24) ---------------------------

    def test_timeout_produces_an_alert_value_and_no_exception(self):
        with self.fake_open(TimeoutError("timed out")):
            failure = bc.ingest_document("a.md", b"x")
        self.assertIsInstance(failure, bc.BackendFailure)
        self.assertEqual(failure.code, "BACKEND_TIMEOUT")
        self.assertTrue(failure.message)

    def test_unreachable_backend_produces_an_alert_value_and_no_exception(self):
        with self.fake_open(urllib.error.URLError(ConnectionRefusedError("refused"))):
            failure = bc.search("anything")
        self.assertIsInstance(failure, bc.BackendFailure)
        self.assertEqual(failure.code, "BACKEND_UNREACHABLE")
        self.assertIn("127.0.0.1:8090", failure.message)

    def test_socket_timeout_during_read_is_a_timeout_alert(self):
        with self.fake_open(OSError("read timed out")) as opened:
            opened.side_effect = OSError("read timed out")
            failure = bc.chat("question")
        self.assertIsInstance(failure, bc.BackendFailure)
        self.assertIn(failure.code, ("BACKEND_UNREACHABLE", "BACKEND_TIMEOUT"))

    # ---- request hygiene -------------------------------------------------------------------

    def test_file_name_cannot_inject_header_lines(self):
        with self.fake_open(FakeResponse(INGEST_OK)) as opened:
            bc.ingest_document('evil"\r\nX-Injected: 1.md', b"x")
        body = opened.call_args.args[0].data
        self.assertNotIn(b"\r\nX-Injected", body)

    def test_client_module_never_reads_the_api_key(self):
        source = CLIENT_SOURCE.read_text(encoding="utf-8")
        tree = ast.parse(source)
        # The KEY_MISSING message names the variable and the docstrings say "environment", so check code identifiers
        # only (strings and comments are ignored). Nothing in this module may read the environment (C-30).
        identifiers = {node.attr for node in ast.walk(tree) if isinstance(node, ast.Attribute)}
        identifiers |= {node.id for node in ast.walk(tree) if isinstance(node, ast.Name)}
        self.assertNotIn("getenv", identifiers)
        self.assertNotIn("environ", identifiers)
        imported = {alias.name for node in ast.walk(tree) if isinstance(node, ast.Import) for alias in node.names}
        imported |= {node.module for node in ast.walk(tree) if isinstance(node, ast.ImportFrom) and node.module}
        self.assertNotIn("os", imported)
        self.assertNotIn("dotenv", imported)
        self.assertNotIn("openai", imported)


if __name__ == "__main__":
    unittest.main()
