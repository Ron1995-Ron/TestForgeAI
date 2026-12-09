# Technical Plan — TestForge AI

Status: Approved v1, Revisions 2 to 6. Revision 7 (test execution) is approved (see §9 Revision Log). T007 is implemented. T008 and T009 have not started.
Governed by: `specs/constitution.md`. Implements: `specs/spec.md`. Executed via: `specs/tasks.md`.

## 1. Architecture Overview

```
┌──────────────────────────── app.py (UI only) ───────────────────────────┐
│  sidebar: model select / custom ID, framework toggle                    │
│  main: story + AC inputs, generate buttons, tables, code tabs, downloads│
│  st.session_state: results and errors                                   │
└──────────┬───────────────────────────┬──────────────────────┬───────────┘
           │                           │                      │
           ▼                           ▼                      ▼
┌─────────────────────┐   ┌──────────────────────┐  ┌──────────────────────┐
│ prompts/            │   │ services/            │  │ utils/               │
│ test_prompts.py     │──▶│ llm_client.py        │  │ exporter.py          │
│ builders, no I/O    │   │ OpenRouter + validate│  │ DataFrame/CSV/XLSX/zip│
└─────────────────────┘   └──────────┬───────────┘  └──────────────────────┘
                                     │ HTTPS
                                     ▼
                          https://openrouter.ai/api/v1
```

Dependency direction (C-20): `app.py` → `services/`, `prompts/`, `utils/`. `services/` → `prompts/`. `prompts/` and `utils/` import nothing from the project.

**Execution path (Revision 7).** The Run action goes `app.py` → `services/test_runner.py` → a temporary workspace built from the `java_runner/pom.xml` template → a `mvn` child process → Surefire XML reports, which `services/test_runner.py` reads back. The subprocess is external I/O, so it lives in `services/` (C-17). `app.py` never starts a process. `utils/exporter.py` only supplies the file bytes.

## 2. Directory Tree

```
TestForgeAI/
├── app.py                      # Streamlit entry point (UI, session state)
├── services/
│   ├── __init__.py             # empty; makes the folder an explicit package
│   ├── llm_client.py           # OpenRouter client, model call, schema validation
│   └── test_runner.py          # (Revision 7) runner workspace, Maven run, result parsing
├── java_runner/                # (Revision 7) Maven template copied per run; never run in place
│   └── pom.xml                 # Playwright 1.47.0; profiles junit5 (default) and testng
├── prompts/
│   ├── __init__.py             # empty
│   └── test_prompts.py         # system/user prompt builders for both generators
├── utils/
│   ├── __init__.py             # empty
│   └── exporter.py             # DataFrame, CSV, Excel, Java file names, zip bundle
├── tests/                      # added in T006 (stdlib unittest; no extra dependency)
│   ├── test_app.py             # T005 AST and AppTest checks
│   ├── test_exporter.py
│   ├── test_llm_validation.py
│   ├── test_prompts.py
│   └── test_test_runner.py     # (Revision 7, T007) stub-mvn tests; no Maven or network needed
├── specs/
│   ├── constitution.md
│   ├── spec.md
│   ├── plan.md
│   └── tasks.md
├── requirements.txt
├── .env.example               # OPENROUTER_API_KEY=your_key_here
├── .env                       # local only, git-ignored
├── .gitignore
└── CLAUDE.md
```

Decision: `__init__.py` files are added so the three packages are explicit. This is a small change from the no-`__init__.py` layout in the earlier proposal; it is listed for approval.

## 3. Constants and Shared Types

Defined in the module noted, and imported elsewhere rather than redefined.

```python
# services/llm_client.py
OPENROUTER_BASE_URL = "https://openrouter.ai/api/v1"
APP_REFERER = "https://localhost"        # optional OpenRouter attribution header
APP_TITLE = "TestForge AI"               # optional OpenRouter attribution header
CURATED_PRESET_MODELS: tuple[str, ...] = (   # candidates, in dropdown order
    "anthropic/claude-sonnet-5.5",
    "anthropic/claude-opus-5.5",
    "google/gemini-4-neon",
    "deepseek/deepseek-v4.1-flash",
    "nvidia/nemotron-3-ultra:free",
)
DEFAULT_MODELS: tuple[str, ...] = ()     # verified subset of CURATED_PRESET_MODELS, written in T002
DEFAULT_TEMPERATURE: float = 0.2
MANUAL_CATEGORIES: tuple[str, ...] = ("Positive", "Negative", "Edge", "Boundary")
JAVA_PACKAGE_DEFAULT = "com.testforge.automation"
JAVA_RESERVED_WORDS: frozenset[str] = frozenset({...})   # full Java keyword list, entered in T002

# prompts/test_prompts.py
Framework = Literal["JUnit 5", "TestNG"]

# services/test_runner.py (Revision 7)
RUN_TIMEOUT_SECONDS: float = 120.0       # whole Maven run, including start-up; see §8 item 6
RUN_LOG_MAX_CHARS: int = 200_000         # stored log cap; the tail is kept (FR-5.5)
TEST_BASE_URL_PROPERTY = "testforge.baseUrl"   # system property read by generated tests (FR-3.7)
GENERATED_DEFAULT_BASE_URL = "http://localhost:8080"  # prompts/test_prompts.py; the fallback declared in the generated Test class (FR-3.7)
RUN_ENV_ALLOWLIST: tuple[str, ...] = (   # the only variables the child process inherits (FR-5.9)
    "PATH", "HOME", "LANG", "LC_ALL", "TMPDIR", "JAVA_HOME", "MAVEN_OPTS", "PLAYWRIGHT_BROWSERS_PATH",
    # Windows needs these to start a process and locate the user profile (README supports Windows).
    "SYSTEMROOT", "SYSTEMDRIVE", "USERPROFILE", "TEMP", "TMP", "PATHEXT", "COMSPEC",
)
```

`DEFAULT_MODELS` is intentionally empty in this plan. T002 queries `GET /api/v1/models` and copies into `DEFAULT_MODELS` only the `CURATED_PRESET_MODELS` slugs that appear in the live catalogue. Missing slugs are dropped and reported, never guessed. If `DEFAULT_MODELS` ends up empty, the dropdown is hidden and the custom model ID field is required.

## 4. Module Contracts

### 4.1 `services/llm_client.py`

```python
class LLMError(Exception):
    """Base class. The message is safe to show in the UI."""

class MissingAPIKeyError(LLMError):
    """OPENROUTER_API_KEY is unset or empty (FR-4.1)."""

class LLMAPIError(LLMError):
    """OpenRouter returned an HTTP error or the request failed (FR-4.3)."""
    status_code: int | None
    reason: str                          # short, key-free text

class MalformedLLMOutputError(LLMError):
    """Output is not JSON or fails schema validation (FR-4.2)."""
    raw_output: str

def load_api_key() -> str:
    """Call load_dotenv(), then return OPENROUTER_API_KEY.
    Raises MissingAPIKeyError if the value is missing or blank."""

def resolve_model(preset: str | None, custom_override: str | None) -> str:
    """Return the custom ID if non-blank, else the preset.
    Raises ValueError if the result is not `provider/model` (FR-1.2)."""

def get_client(api_key: str) -> OpenAI:
    """OpenAI(base_url=OPENROUTER_BASE_URL, api_key=api_key, default_headers={...})."""

def chat_json(
    client: OpenAI,
    *,
    model: str,
    system_prompt: str,
    user_prompt: str,
    temperature: float = DEFAULT_TEMPERATURE,
) -> dict:
    """Call chat.completions.create with response_format={"type": "json_object"}
    and parse the first choice's content as a JSON object.

    If OpenRouter rejects response_format for this model (HTTP 400), retry once
    without it, relying on the prompt's JSON-only instruction.
    Maps openai.RateLimitError and openai.APIError to LLMAPIError.
    Raises MalformedLLMOutputError if the content is not a JSON object."""

def generate_manual_test_cases(
    client: OpenAI, *, model: str, story: str, acceptance_criteria: str
) -> tuple[list[dict], list[str]]:
    """Build prompts, call chat_json, validate.
    Returns (test_cases, warnings). warnings lists missing categories (FR-2.3)."""

def generate_java_pom(
    client: OpenAI,
    *,
    model: str,
    story: str,
    acceptance_criteria: str,
    framework: Framework,
    java_package: str,
) -> dict:
    """Validate java_package (validate_java_package), build prompts (the prompt names
    the package), call chat_json, then validate_java_pom, which applies the package.
    Returns {"feature_name": str, "page_class_code": str, "test_class_code": str}, where both
    sources already carry the configured package declaration."""

def validate_java_package(name: str) -> str:
    """Return the stripped name, or raise ValueError (FR-1.5, AC-16).
    Rules: matches ^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)*$ and no segment is in
    JAVA_RESERVED_WORDS."""

def apply_java_package(source: str, java_package: str) -> str:
    """Replace the first `package ...;` line with `package {java_package};`, or
    prepend one if the source has none. Pure string transform (FR-3.6, AC-15)."""

def validate_manual_test_cases(payload: dict) -> tuple[list[dict], list[str]]:
    """Schema checks in section 5.1. Raises MalformedLLMOutputError on failure.
    Returns (cases, warnings)."""

def validate_java_pom(payload: dict, framework: Framework, java_package: str) -> dict:
    """Schema checks in section 5.2, then package normalization. Raises
    MalformedLLMOutputError on failure. Returns the payload with corrected sources."""
```

Note: `generate_*` functions compose `prompts/` and `chat_json`. The `prompts/` import happens here, not in `app.py`.

### 4.2 `prompts/test_prompts.py`

```python
MANUAL_TEST_SYSTEM_PROMPT: str   # role, four categories, JSON-only output, schema from 5.1
JAVA_POM_SYSTEM_PROMPT: str      # POM rules from constitution C-11..C-16, schema from 5.2

def build_manual_test_prompt(story: str, acceptance_criteria: str) -> tuple[str, str]:
    """Return (system_prompt, user_prompt). Pure string building, no I/O."""

def build_java_pom_prompt(
    story: str, acceptance_criteria: str, framework: Framework, java_package: str
) -> tuple[str, str]:
    """Return (system_prompt, user_prompt). The framework is named explicitly
    in the user prompt and the system prompt forbids the other one (C-15).
    The java_package is named in the user prompt as the required package line."""
```

Prompt inputs are wrapped in delimiters (for example, `<story>...</story>`) so user text cannot override instructions. A blank acceptance criteria field is passed as "(none provided)".

**Revision 7 addition to `JAVA_POM_SYSTEM_PROMPT`:** the prompt tells the model that the Test class declares `private static final String DEFAULT_BASE_URL = "<GENERATED_DEFAULT_BASE_URL>";`, reads the site root with `System.getProperty("testforge.baseUrl", DEFAULT_BASE_URL)`, and navigates from there. The Page class receives the `Page` object and holds no host. The user prompt never contains the Target URL, because the URL is supplied at run time, not at generation time (FR-3.7). The validator checks this in §5.2 rules 10 and 11.

### 4.3 `utils/exporter.py`

```python
MANUAL_TEST_COLUMNS: tuple[str, ...] = (
    "Test ID", "Category", "Title", "Preconditions", "Steps", "Expected Result",
)

def steps_to_cell(steps: list[str]) -> str:
    """["Open page", "Enter x"] -> "1. Open page\n2. Enter x"."""

def manual_cases_to_dataframe(cases: list[dict]) -> pd.DataFrame:
    """Map snake_case keys to the display columns in MANUAL_TEST_COLUMNS order (FR-2.2)."""

def dataframe_to_csv_bytes(df: pd.DataFrame) -> bytes:
    """UTF-8 with BOM (encoding="utf-8-sig"), CRLF line endings, no index (FR-2.4).
    Cells that start with = + - @ or a tab/CR are prefixed with an apostrophe so
    spreadsheet apps do not evaluate them as formulas (export-only; the UI table
    shows the original text)."""

def dataframe_to_xlsx_bytes(df: pd.DataFrame) -> bytes:
    """Single sheet 'Test Cases' written through pandas + openpyxl into io.BytesIO,
    no index (FR-2.5). Styling: header row bold and frozen; column widths fitted to
    content (min 10, max 60 characters); Steps and other wrapped text top-aligned.
    The same formula-neutralising rule as the CSV export applies."""

def java_file_names(feature_name: str) -> tuple[str, str]:
    """Return ('<F>Page.java', '<F>Test.java'). Validates PascalCase (5.2).
    Raises ValueError for any other name."""

def java_file_bytes(source: str) -> bytes:
    """UTF-8 bytes of one Java source, with a trailing newline. No BOM.
    Raises ValueError if the source is blank."""

def java_files(
    feature_name: str, page_class_code: str, test_class_code: str
) -> list[tuple[str, bytes]]:
    """Return [(page_file_name, page_bytes), (test_file_name, test_bytes)].
    Backs the individual .java download buttons (FR-3.4)."""

def java_bundle_name(feature_name: str) -> str:
    """Return '<F>Automation.zip' (FR-3.4)."""

def build_java_bundle(
    feature_name: str, page_class_code: str, test_class_code: str
) -> tuple[str, bytes]:
    """Return ('<F>Automation.zip', zip_bytes). Uses zipfile.ZipFile over io.BytesIO.
    Archive root holds exactly the two .java entries from java_files (FR-3.4, AC-08)."""
```

`utils/exporter.py` does not know about Streamlit. `app.py` passes the bytes to `st.download_button`.

### 4.4 `app.py`

`app.py` contains no prompt text and no `openai` import (C-03). It calls `services.llm_client` and `utils.exporter`, and `prompts` is reached only through `services`.

Session state keys and defaults:

| Key | Type | Default | Set by |
|---|---|---|---|
| `story_text` | `str` | `""` | story text area |
| `acceptance_criteria` | `str` | `""` | AC text area |
| `model_preset` | `str \| None` | `None` | sidebar dropdown |
| `custom_model_id` | `str` | `""` | sidebar text input |
| `framework` | `str` | `"JUnit 5"` | sidebar radio |
| `java_package` | `str` | `"com.testforge.automation"` | sidebar text input (FR-1.5) |
| `manual_cases` | `list[dict] \| None` | `None` | Generate test cases |
| `manual_warnings` | `list[str]` | `[]` | Generate test cases |
| `java_result` | `dict \| None` | `None` | Generate Java automation |
| `manual_error` | `str \| None` | `None` | manual generator failure (FR-4.6) |
| `java_error` | `str \| None` | `None` | Java generator failure (FR-4.6) |
| `manual_raw_output` | `str \| None` | `None` | manual malformed-output path (FR-4.2) |
| `java_raw_output` | `str \| None` | `None` | Java malformed-output path (FR-4.2) |
| `input_errors` | `list[str]` | `[]` | failed input checks at the last Generate click (FR-1.6). The missing-key notice (FR-4.1) is not stored; it renders live at the top of the page. |
| `java_framework` | — | — | Not a separate key (Revision 8). The framework the suite was generated with is `java_result["framework"]`, which the run uses (FR-5.8). A second copy would be a second source of truth. |
| `target_url` | `str` | `""` | Java POM tab Target URL input (FR-5.1). |
| `run_result` | `RunResult \| None` | `None` | Run Playwright Tests (FR-5.6, FR-5.7). |
| `run_target_url` | `str` | `""` | Run Playwright Tests; the URL the last run used, shown with its result (Revision 8). Cleared at Generate. |
| `run_log` | `str` | `""` | Run Playwright Tests; the full log, set when the run ends. The live view is a local buffer during the run (FR-5.5, Revision 8). |
| `run_error` | `str \| None` | `None` | Run Playwright Tests; the reason for a non-PASSED status, shown as an alert (FR-5.7). |

Flow rules:
- A generate button runs only inside `if st.button(...):`. Download buttons rerun the script, but they do not enter that branch, so no LLM call is made (AC-14).
- Results and errors are stored in session state and rendered from it on every run (C-04, AC-13).
- The single **Generate Test Suite** action (FR-1.6) first runs every input check: story not blank, model resolves (`resolve_model`), and Java package valid (`validate_java_package`). If any check fails, it shows the errors and makes no call (AC-01, AC-02, AC-16).
- Then it loads the key (`load_api_key`, then `get_client`). A failure sets `config_error` and stops.
- Then it runs `generate_manual_test_cases` and `generate_java_pom` in sequence inside one spinner. Each sets its own `*_error` or result (FR-4.6). Clearing happens at the start of the action, and only the action itself clears results (FR-1.4).
- The Java sidebar package and model ID are also validated live as the user types, so the inline error shows before the click (AC-02, AC-16).
- The **Load Sample User Story** button runs as an `on_click` callback, which sets widget values before the widgets render.
- Download buttons use `on_click="ignore"`. They do not rerun the script (AC-14).
- Blank story is checked before any network call (AC-01).
- Java generation first calls `validate_java_package(java_package)`. An invalid package shows an inline error and makes no network call (AC-16).
- The client is created per request from `load_api_key()`. Missing-key errors are caught at this point, so the app still renders (AC-10).

Run flow rules (Revision 7):
- **Run Playwright Tests** runs only inside `if st.button(...):`. Its `disabled` flag is true unless `java_result` is set and `validate_target_url(target_url)` passes (AC-18). The inline error under the Target URL field comes from the same validator, so the message shows before the click.
- On click, the app calls `services.test_runner.run_generated_suite(...)` with the suite in `java_result`, and its `framework` (FR-5.8, AC-27). It passes `on_output`, which appends each line to a local buffer and updates a `st.code` placeholder inside a `st.status` container, at most every 0.25 seconds (FR-5.5). The callback runs on the script thread, so it can update Streamlit directly. `run_generated_suite` is used instead of `build_workspace` plus `run_suite` so the workspace is always removed (FR-5.9).
- The full log is stored in `run_log` when the run ends. The `RunResult` is stored in `run_result`. Errors, including unexpected runner exceptions, are stored in `run_error` and shown as alerts (C-24). All of these render from session state on every rerun (C-04, AC-13 for results).
- The Run section is shown only after a suite exists. Its URL field is `target_url`. The button is disabled, with the reason shown, until a suite exists and the URL is valid (AC-18).
- `app.py` contains no `subprocess`, `os`, `shutil`, `tempfile`, or `threading` import, and it does not call `Popen`, `killpg`, or `kill`. These are checked by AST tests in `tests/test_app.py`.
- The run makes no OpenRouter call and does not read `.env` (AC-26, FR-5.9).
- Download buttons keep `on_click="ignore"`, so a download never starts a run (AC-14).
- A rerun of the app during a run is not handled in v1. Streamlit stops the script on a rerun, and the child process is killed through the runner's `finally` block (§4.5).

### 4.5 `services/test_runner.py` (Revision 7, FR-5)

This module owns the subprocess and the workspace. It imports `utils.exporter` for the file bytes (C-20) and imports nothing from `app.py`. It makes no network call of its own. Maven may download dependencies on first use (§8 item 5).

```python
class RunStatus(str, Enum):
    PASSED = "PASSED"                       # Maven exit 0, no failing test (FR-5.7)
    FAILED = "FAILED"                       # tests ran; at least one FAIL or ERROR
    BUILD_ERROR = "BUILD_ERROR"             # "COMPILATION ERROR" in the log, no reports
    TIMEOUT = "TIMEOUT"                     # killed after timeout_s
    TOOLCHAIN_MISSING = "TOOLCHAIN_MISSING" # java or mvn not on PATH
    ERROR = "ERROR"                         # any other failure before tests ran

@dataclass(frozen=True)
class TestCaseResult:
    class_name: str                         # fully qualified test class
    name: str                               # test method name
    status: Literal["PASS", "FAIL", "ERROR", "SKIPPED"]
    message: str                            # failure or error text; "" when PASS or SKIPPED

@dataclass(frozen=True)
class RunResult:
    status: RunStatus
    framework: Framework                    # the framework the suite was run under (FR-5.8)
    test_cases: tuple[TestCaseResult, ...]  # empty for BUILD_ERROR, TIMEOUT, TOOLCHAIN_MISSING
    log: str                                # stdout and stderr, capped at RUN_LOG_MAX_CHARS (FR-5.5)
    reason: str                             # short UI-safe summary; "" when PASSED

def validate_target_url(url: str) -> str:
    """Strip whitespace. Require scheme http or https and a non-empty host.
    Return the stripped URL, or raise ValueError (FR-5.1, AC-18)."""

def missing_toolchain(mvn_executable: str | None = None) -> list[str]:
    """Return the names among 'java' and 'mvn' that shutil.which() cannot find (AC-24).
    mvn_executable, when given, replaces the 'mvn' lookup (used by the stubbed tests)."""

def build_workspace(
    *,
    feature_name: str,
    page_class_code: str,
    test_class_code: str,
    java_package: str,
    parent_dir: Path,
) -> Path:
    """Validate java_package (validate_java_package from services.llm_client). Create a new
    directory under parent_dir with tempfile.mkdtemp. Copy java_runner/pom.xml into it.
    Write the two sources from utils.exporter.java_files() (same bytes as the downloads)
    to src/test/java/<package path>/. Each source must contain exactly one package line equal
    to java_package, or ValueError is raised. This is a guard: validate_java_pom already
    corrected the line. Return the workspace root (FR-5.3, AC-19).
    The framework selects the Maven profile at run time, not at build time."""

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
    """Public entry point used by the UI (T008). Creates a tempfile.TemporaryDirectory,
    calls build_workspace and run_suite inside it, and removes the directory on exit,
    including when an exception is raised (FR-5.9). The UI never touches the workspace."""

def run_suite(
    workspace: Path,
    *,
    framework: Framework,
    target_url: str,
    timeout_s: float = RUN_TIMEOUT_SECONDS,
    on_output: Callable[[Literal["stdout", "stderr"], str], None] | None = None,
    mvn_executable: str | None = None,      # tests pass a stub here; app.py never does
) -> RunResult:
    """Run, with cwd=workspace and an argument list (no shell):
        mvn -B -ntp -P<junit5|testng> test -D<TEST_BASE_URL_PROPERTY>=<target_url>
    Process details:
    - subprocess.Popen with start_new_session=True, so the whole group can be killed.
    - One reader thread per stream. The reader threads only put (stream, line) pairs on a
      queue.Queue. They never call on_output and never touch Streamlit. The calling thread
      (the Streamlit script thread) takes items off the queue and calls on_output, so each
      line appears as it arrives (AC-23). Streamlit elements must not be written from other threads.
    - env = only the RUN_ENV_ALLOWLIST keys that exist in os.environ (FR-5.9, AC-25).
    - Deadline = timeout_s. On expiry: os.killpg(SIGKILL), wait, return TIMEOUT (AC-22).
    - try/finally guarantees the group is killed if the caller raises or the rerun stops the script.
    Status derivation, in order:
      1. timed out                                       -> TIMEOUT
      2. mvn not found                                    -> TOOLCHAIN_MISSING (checked before start)
      3. exit 0                                           -> PASSED
      4. reports contain any FAIL or ERROR                -> FAILED
      5. no reports and "COMPILATION ERROR" in the log    -> BUILD_ERROR
      6. anything else                                    -> ERROR
    Test cases come from parse_surefire_reports(workspace / "target" / "surefire-reports").
    The stored log is truncated to its last RUN_LOG_MAX_CHARS characters, with a note."""

def parse_surefire_reports(reports_dir: Path) -> tuple[TestCaseResult, ...]:
    """Read every TEST-*.xml file. Each <testcase> maps to one TestCaseResult:
    <failure> -> FAIL, <error> -> ERROR, <skipped> -> SKIPPED, otherwise PASS.
    The message is the element's message attribute, or its text if the attribute is empty.
    Pure file read with the standard library (xml.etree.ElementTree). No network (C-23)."""
```

Constitution note: C-17 lists the OpenRouter client as the example of `services/`' external I/O. Running a subprocess is the same kind of work, so it stays in `services/` without a rule change. Running generated code is a new kind of risk, and §8 item 8 proposes a constitution rule for it.

### 4.6 `java_runner/pom.xml` (Revision 7)

A Maven template. It is never built in place. Each run copies it into a fresh workspace (§4.5), so the repository's `java_runner/` stays clean and no `target/` directory is created in the project.

Pinned versions (verified against the Revision 7 request, not yet downloaded here):
- Java release: 21. The JDK on this machine is `openjdk 21.0.13`.
- `com.microsoft.playwright:playwright` 1.47.0 (all profiles).
- Profile `junit5` (`activeByDefault`): `org.junit.jupiter:junit-jupiter` 5.10.2 (test scope).
- Profile `testng`: `org.testng:testng` 7.10.2 (test scope).
- `maven-surefire-plugin` 3.2.5. Surefire writes `target/surefire-reports/TEST-<class>.xml`, which `parse_surefire_reports` reads.

Because `activeByDefault` is turned off when another profile is named with `-P`, the framework is chosen by `-Pjunit5` or `-Ptestng` on each run. Only one framework's dependencies are on the classpath at a time. The template has no `src/test/java`. `build_workspace` adds it.

## 5. Structured Output Schemas

These are the contracts the model must meet. `validate_*` enforces them (C-10).

### 5.1 Manual test cases

Model response:

```json
{
  "test_cases": [
    {
      "test_id": "TC-001",
      "category": "Positive",
      "title": "Login succeeds with valid credentials",
      "preconditions": "A registered user account exists",
      "steps": ["Open the login page", "Enter a valid email", "Enter the correct password", "Click Sign in"],
      "expected_result": "The user lands on the dashboard"
    }
  ]
}
```

Validation rules:
1. Top level is an object with a non-empty `test_cases` array.
2. Each case has exactly the keys `test_id`, `category`, `title`, `preconditions`, `steps`, `expected_result`. Missing keys are errors. Extra keys are dropped.
3. `category` is one of `Positive`, `Negative`, `Edge`, `Boundary`.
4. `steps` is a non-empty list of non-empty strings.
5. `test_id`, `title`, `preconditions`, and `expected_result` are non-empty strings after stripping.
6. `test_id` values are unique across the response.
7. Any category with no cases produces a warning string, not an error (FR-2.3).

### 5.2 Java POM

Model response:

```json
{
  "feature_name": "Login",
  "page_class_code": "package com.testforge.automation;\n\nimport com.microsoft.playwright.*;\n\npublic class LoginPage { ... }",
  "test_class_code": "package com.testforge.automation;\n\nimport com.microsoft.playwright.*;\nimport org.junit.jupiter.api.Test;\n\npublic class LoginTest { ... }"
}
```

The model does not choose file names. `java_file_names` derives them from `feature_name`, so names cannot drift from class names.

Validation rules:
1. `feature_name` matches `^[A-Z][A-Za-z0-9]*$` (PascalCase, no spaces).
2. `page_class_code` contains `public class {feature_name}Page`.
3. `test_class_code` contains `public class {feature_name}Test`.
4. Package normalization (C-14, FR-3.6). The model's package declaration is not rejected. `apply_java_package(source, java_package)` is applied to both sources, which corrects a missing or different package. Postcondition: each source has exactly one `package` line, equal to `java_package`.
5. `page_class_code` contains at least one of `getByRole(`, `getByLabel(`, `getByTestId(` (C-12, AC-09).
6. Neither source contains `Thread.sleep` (C-16).
7. `test_class_code` contains `@Test`.
8. Framework check (C-15, AC-06, AC-07):
   - JUnit 5: `test_class_code` contains `import org.junit.jupiter.api.Test;` and does not contain `org.testng`.
   - TestNG: `test_class_code` contains `import org.testng.annotations.Test;` and does not contain `org.junit`.
9. Page and Test are separate strings (C-13). They are never merged.
10. (Revision 7, FR-3.7, AC-28) `test_class_code` contains `System.getProperty("testforge.baseUrl")`.
11. (Revision 7, FR-3.7, AC-28) No string literal in either source starts with `"http://` or `"https://`, with one exception: the Test class has exactly one `DEFAULT_BASE_URL` declaration, whose value is `GENERATED_DEFAULT_BASE_URL`. Only the quoted form is checked, so a URL in a comment does not fail the rule.

## 6. Error Mapping

| Condition | Raised as | UI message (FR-4) |
|---|---|---|
| Key missing or blank | `MissingAPIKeyError` | "OPENROUTER_API_KEY is not set. Add it to your .env file." |
| Invalid custom model ID | `ValueError` from `resolve_model` | Inline under the model field; no API call |
| Invalid Java package | `ValueError` from `validate_java_package` | Inline under the package field; no API call (AC-16) |
| Non-JSON or schema failure | `MalformedLLMOutputError` | "The model returned an unexpected response. Try again or choose a different model." + raw output in expander |
| HTTP 429 | `LLMAPIError(status_code=429)` | "OpenRouter rate limit reached. Wait a moment and try again." |
| Other HTTP or network error | `LLMAPIError` | "OpenRouter request failed (HTTP {code}): {reason}" |
| Target URL blank or not http(s) | `ValueError` from `validate_target_url` | Inline under the Target URL field; Run disabled; no process started (AC-18) |
| `java` or `mvn` not on PATH | `RunStatus.TOOLCHAIN_MISSING` | Error alert naming the missing tool (AC-24) |
| Generated code does not compile | `RunStatus.BUILD_ERROR` | Error alert; compiler output in the log expander (AC-29) |
| Run exceeds the timeout | `RunStatus.TIMEOUT` | Error alert with the limit in seconds; process tree killed (AC-22) |
| One or more tests fail | `RunStatus.FAILED` | Results table with the failure message for each failing test (AC-21) |
| Maven or Playwright cannot download a dependency or browser | `RunStatus.ERROR` | Error alert; the Maven or Playwright message is in the log |

`reason` is taken from the provider's error message, with any key-like string redacted before it is stored or shown (C-07).

## 7. Dependencies

No new runtime dependencies. Everything above uses `streamlit`, `openai`, `python-dotenv`, `pandas`, `openpyxl`, and the standard library (`zipfile`, `json`, `re`, `io`, `unittest`).

Revision 7 adds no Python dependency. It needs these tools on the machine that runs the app:
- JDK 21. Verified: `openjdk 21.0.13` at `/usr/bin/javac`.
- Maven 3.9 or later. Verified: Maven 3.9.12 at `/usr/bin/mvn`.
- Network access to Maven Central on the first run. The Playwright and TestNG JARs are not in the local cache: `~/.m2` has no `com/microsoft/playwright` and no `org/testng/testng` 7.x. Only JUnit Jupiter 6.0.3 and platform launcher 1.12.2 are present, and the template pins different versions.
- Playwright Chromium for 1.47.0, installed once (§8 item 5).

## 8. Open Technical Points (resolved in the task noted)

1. Whether a given OpenRouter model accepts `response_format={"type": "json_object"}`. Handled by the single retry without it in `chat_json` (T002). Confirm against OpenRouter's docs.
2. Confirmed model slugs. The five `CURATED_PRESET_MODELS` are checked against `GET /api/v1/models`, and only confirmed slugs go into `DEFAULT_MODELS` (T002). The Claude entries use the dotted form from the approved spec (`claude-sonnet-5.5`). T002 records the exact live slug, which may differ.
3. Syntax-highlighting approach: `st.code(language="java")` is the planned choice. No extra dependency (T005).
4. Java package handling: the prompt names the package, and the code corrects the model's package line in `validate_java_pom`. Correction is done in code because the model's output is not trusted to match (T002, T006).
5. **Browser and dependency setup (Revision 7).** Playwright 1.47.0 needs the Chromium build it was released with. The local cache at `~/.cache/ms-playwright` holds `chromium-1248` and `chromium-1255`, which 1.47.0 will not use. The one-time setup is the Playwright CLI (`com.microsoft.playwright.CLI install chromium`, run through Maven in the template), which needs network access. It runs outside the run timeout and is documented in the README (T009). A first Maven run also downloads JARs, so its timing is not representative.
6. **Timeout budget (Revision 7).** The request suggested 60 seconds. A warm run is expected to fit in 60 seconds. A cold run, with dependency download and Chromium launch, may not. The default is 120 seconds (`RUN_TIMEOUT_SECONDS`), and T009 measures both cold and warm runs. The value is a single constant, so it can be changed after measurement.
7. **Surefire forwarding of `-Dtestforge.baseUrl` (Revision 7).** The plan assumes Surefire passes Maven user properties through to the forked test JVM. T009 verifies this. If it does not hold, the fallback is an environment variable that the generated Test class reads. That fallback would be a second revision of FR-3.7.
8. **Running generated code (Revision 7, approved).** The Run action executes code written by a model. The controls are: a fresh workspace per run, removed afterwards; an argument list with no shell; an environment allowlist that excludes the API key; a timeout that kills the process group; and an authorisation caution in the UI (FR-5.2). These are recorded as constitution rule C-27 in `specs/constitution.md`.

## 9. Revision Log

- **Revision 2 (approved):**
  - §3: `CURATED_PRESET_MODELS` added. `DEFAULT_MODELS` is filled from verified slugs (T002). `JAVA_PACKAGE` replaced by `JAVA_PACKAGE_DEFAULT` (`com.testforge.automation`) and `JAVA_RESERVED_WORDS`.
  - §4.1: `validate_java_package` and `apply_java_package` added. `generate_java_pom` and `validate_java_pom` take `java_package`.
  - §4.2: `build_java_pom_prompt` takes `java_package`.
  - §4.4: `java_package` session-state key and AC-16 flow rule added.
  - §5.2: package rule changed from "must contain the fixed package" to "normalize, then postcondition".
  - §6: invalid Java package error row added.
  - Revision 5 (T005 brief): §4.4 session keys `error_message` and `raw_llm_output` split into `manual_error`, `java_error`, `manual_raw_output`, `java_raw_output`, and `config_error`. One Generate Test Suite action with the flow above. Download buttons use `on_click="ignore"`.
- **Revision 3 (requested in the T003 brief; approval pending review):**
  - §4.1, §5.2: Java output keys renamed from `page_source` / `test_source` to `page_class_code` / `test_class_code`. `feature_name` is unchanged. Validation rules 2, 3, 5, 7, and 8 use the new names.
  - §4.2: `prompts/test_prompts.py` builders implemented. The Java system prompt tells the model to return the three keys named above.
  - §4.1: `generate_manual_test_cases` and `generate_java_pom` are completed in T003 (deferred from T002).
- **Revision 4 (rename approved; export decisions flagged for review):**
  - §4.3: `build_java_bundle` parameters renamed to `page_class_code` / `test_class_code`, matching Revision 3. Added `java_file_bytes`, `java_files`, and `java_bundle_name` for the individual downloads.
  - §4.3: export decisions. CSV is written with CRLF line endings. Formula-like cells are neutralised in CSV and XLSX output only. XLSX gets bold, frozen headers and fitted column widths. These are implementation choices made in T004 and flagged for review.
- **Revision 7 (approved by the user; all five decisions):**
  - Decision 1: `Popen` with streamed logs (§4.5). Reader threads hand lines to the script thread through a queue.
  - Decision 2: `RUN_TIMEOUT_SECONDS = 120`.
  - Decision 3: the generated Test class falls back to `GENERATED_DEFAULT_BASE_URL` (`http://localhost:8080`) when the property is missing or blank. §4.2 and §5.2 rule 11 are updated to match. The default value was chosen by the agent for the approved fallback.
  - Decision 4: `java_runner/pom.xml` template (§4.6).
  - Decision 5: constitution rule C-27 (§8 item 8).
  - §4.5: `run_generated_suite` (public entry point that removes its workspace), `build_workspace` without the framework parameter and with a package guard, `missing_toolchain(mvn_executable)`.
  - §1: execution path added. The subprocess lives in `services/`.
  - §2: `services/test_runner.py`, `java_runner/pom.xml`, and `tests/test_test_runner.py` added. `tests/test_app.py` was missing from the tree and is now listed.
  - §3: `RUN_TIMEOUT_SECONDS` (120), `RUN_LOG_MAX_CHARS`, `TEST_BASE_URL_PROPERTY`, `RUN_ENV_ALLOWLIST`.
  - §4.2: `JAVA_POM_SYSTEM_PROMPT` asks for the `testforge.baseUrl` property. The user prompt does not carry the URL (FR-3.7).
  - §4.4: session keys `java_framework`, `target_url`, `run_result`, `run_log`, `run_error`, and the run flow rules.
  - §4.5 (new): `services/test_runner.py` contract, RunStatus, status derivation, and surefire parsing.
  - §4.6 (new): `java_runner/pom.xml` template and its pinned versions.
  - §5.2: rules 10 and 11 (base URL property; no hardcoded http(s) literal).
  - §6: rows for the run error conditions.
  - §7: no new Python dependency. The required tools and the cache finding are listed.
  - §8: items 5 to 8 (browser setup, timeout, property forwarding, C-27 now recorded in the constitution).
- **Revision 8 (T008 implementation notes; no requirement change):**
  - §4.4: `java_framework` is not a separate session key. The run reads `java_result["framework"]`. `run_target_url` is added. `run_log` is set when a run ends.
  - §4.4: the UI calls `run_generated_suite`, not `build_workspace` plus `run_suite`, so the workspace is always removed (FR-5.9).
  - The authorisation notice (FR-5.2) is shown as a warning above the Run button. Its wording is the agent's choice and avoids a prompt-text marker used by the AST check.
