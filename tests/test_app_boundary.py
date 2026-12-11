"""Boundary checks for the backend panel in app.py (B-060, FR-036, C-03, C-28).

The manual-test and Java features still use services/llm_client.py, so app.py imports it. These checks cover only
the backend panel: its functions must reach the backend through services/backend_client.py and nothing else, and
app.py must not import the OpenAI SDK or an HTTP library.
"""

import ast
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APP = ROOT / "app.py"
PANEL_PREFIXES = ("_backend", "_render_backend", "_run_backend")
FORBIDDEN_IMPORTS = {"openai", "httpx", "requests", "urllib", "http", "socket", "dotenv", "os"}
FORBIDDEN_NAMES = {"get_client", "generate_manual_test_cases", "generate_java_pom", "llm_client", "load_api_key"}
ALLOWED_ROOTS = {"st"}
ALLOWED_BUILTINS = {"len", "str", "int", "float", "bool", "list", "tuple", "dict", "isinstance", "sorted",
                    "enumerate", "zip", "min", "max", "sum", "any", "all", "repr", "format", "range", "set"}


def _tree() -> ast.Module:
    return ast.parse(APP.read_text(encoding="utf-8"), filename=str(APP))


def _imported_modules(tree: ast.Module) -> set[str]:
    modules: set[str] = set()
    for node in ast.walk(tree):
        if isinstance(node, ast.Import):
            modules.update(alias.name.split(".")[0] for alias in node.names)
        elif isinstance(node, ast.ImportFrom) and node.module:
            modules.add(node.module.split(".")[0])
    return modules


def _backend_client_names(tree: ast.Module) -> set[str]:
    names: set[str] = set()
    for node in ast.walk(tree):
        if isinstance(node, ast.ImportFrom) and node.module == "services.backend_client":
            names.update(alias.asname or alias.name for alias in node.names)
    return names


def _panel_functions(tree: ast.Module) -> list[ast.FunctionDef]:
    return [node for node in tree.body
            if isinstance(node, ast.FunctionDef) and node.name.startswith(PANEL_PREFIXES)]


def _root_name(func: ast.expr) -> str | None:
    while isinstance(func, ast.Attribute):
        func = func.value
    return func.id if isinstance(func, ast.Name) else None


class BackendPanelBoundaryTests(unittest.TestCase):

    def test_app_imports_no_openai_sdk_or_http_library(self):  # C-03, C-28
        imported = _imported_modules(_tree())
        self.assertFalse(imported & (FORBIDDEN_IMPORTS - {"os"}),
                         f"app.py imports {sorted(imported & FORBIDDEN_IMPORTS)}")

    def test_app_imports_backend_client_for_the_panel(self):  # FR-036
        names = _backend_client_names(_tree())
        self.assertTrue({"ingest_document", "search", "chat"} <= names, sorted(names))

    def test_panel_functions_exist(self):  # B-062
        self.assertGreaterEqual(len(_panel_functions(_tree())), 3)

    def test_panel_functions_call_only_streamlit_backend_client_and_their_helpers(self):  # C-03, B-060
        tree = _tree()
        allowed = ALLOWED_ROOTS | _backend_client_names(tree) | {
            node.name for node in _panel_functions(tree)} | ALLOWED_BUILTINS
        violations = []
        for function in _panel_functions(tree):
            for node in ast.walk(function):
                if isinstance(node, ast.Call):
                    root = _root_name(node.func)
                    if root is None:
                        continue
                    if root not in allowed or root in FORBIDDEN_NAMES:
                        violations.append(f"{function.name}:{node.lineno} calls {root}")
                if isinstance(node, ast.Name) and node.id in FORBIDDEN_NAMES:
                    violations.append(f"{function.name}:{node.lineno} references {node.id}")
        self.assertEqual(violations, [])

    def test_panel_never_touches_the_api_key(self):  # C-30
        tree = _tree()
        for function in _panel_functions(tree):
            source = ast.get_source_segment(APP.read_text(encoding="utf-8"), function) or ""
            self.assertNotIn("OPENROUTER", source, function.name)
            self.assertNotIn("api_key", source, function.name)


if __name__ == "__main__":
    unittest.main()
