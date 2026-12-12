# Implementation Tasks — TestForge AI

Status: Approved v1, Revisions 2 to 8. All tasks T001 to T009 are complete and verified. The T006 manual browser check was confirmed by the user. Revision 7 (live test execution) and Revision 8 (approved) govern T007 to T009.
Governed by: `specs/constitution.md`. Requirements: `specs/spec.md`. Design: `specs/plan.md`.

Rules for executing this list:
- Tasks run in order. A task starts only when every task it depends on is checked off.
- A task is checked off only when all of its verification items pass (C-22).
- Each commit or change references its task ID (C-21).

---

## T001 — Project scaffolding and environment

**Depends on:** none
**Covers:** plan §2 (tree), C-01, C-17 to C-19 (package layout)

- [x] Create the package folders `services/`, `prompts/`, `utils/`, each with an empty `__init__.py`.
- [x] Create an empty `tests/` folder with `__init__.py`.
- [x] Create `.venv/` with `python3 -m venv .venv` (Python 3.14.4).
- [x] Install `requirements.txt` into `.venv/`.
- [x] Confirm `python -c "import streamlit, openai, dotenv, pandas, openpyxl"` succeeds inside `.venv/`.

**Verify:**
- [x] Imports in the last step succeed (streamlit 1.68.0, openai 3.66.0, pandas 3.1.2, openpyxl 3.1.5).
- [x] Ignore rules hide `.env`, `.venv/`, and `__pycache__/`, and `.env.example` stays visible. Checked in a throwaway git repo, since the project folder is not a git repo.

---

## T002 — LLM client service (`services/llm_client.py`)

**Depends on:** T001
**Covers:** FR-1.2, FR-4.1 to FR-4.3, C-05 to C-10, plan §4.1, §5, §6

- [x] Define `OPENROUTER_BASE_URL`, `DEFAULT_TEMPERATURE`, `MANUAL_CATEGORIES`, `CURATED_PRESET_MODELS`, `JAVA_PACKAGE_DEFAULT` (`com.testforge.automation`), and `JAVA_RESERVED_WORDS` (the full Java keyword list).
- [x] Define exception classes `LLMError`, `MissingAPIKeyError`, `LLMAPIError`, `MalformedLLMOutputError`.
- [x] Implement `load_api_key()`: `load_dotenv()` on the project `.env`, then read `OPENROUTER_API_KEY`; raise `MissingAPIKeyError` if blank or still the `.env.example` placeholder.
- [x] Implement `resolve_model(preset, custom_override)` with the `provider/model` check.
- [x] Implement `get_client(api_key)` using `openai.OpenAI` with the OpenRouter base URL.
- [x] Implement `chat_json(...)` with JSON mode, a single retry without `response_format` on HTTP 400, error mapping to `LLMAPIError`, and parsing to a dict (with markdown-fence stripping).
- [x] Confirm JSON-mode support for the candidate models against OpenRouter's documentation, and record the result in a comment. Recorded from `supported_parameters` in `/api/v1/models`, which is the live source.
- [x] Query `GET https://openrouter.ai/api/v1/models` and check each `CURATED_PRESET_MODELS` slug against the response. Fill `DEFAULT_MODELS` with the confirmed slugs only, in curated order. Drop any missing slug and list it in the T002 notes. Do not guess or substitute slugs (AC-17).
- [x] Implement `validate_java_package(name)` (regex `^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)*$` plus a reserved-word check on each segment) and `apply_java_package(source, java_package)` (replace the first `package` line, remove later ones, or prepend one).
- [x] Implement `validate_manual_test_cases` (plan §5.1 rules 1–7).
- [x] Implement `validate_java_pom(payload, framework, java_package)` (plan §5.2 rules 1–9). Rule 4 applies `apply_java_package` to both sources and checks that each has exactly one package line equal to `java_package`.
- [x] Make `generate_java_pom` take `java_package`, validate it first, and pass it to the prompt builder. Completed in T003.
- [x] Implement `generate_manual_test_cases` and `generate_java_pom`, which compose `prompts/` and `chat_json`. Completed in T003.
- [x] Ensure no error message or log line contains the API key (C-07). Covered by redaction tests.

**Verify:**
- `resolve_model("", "bad-id")` raises `ValueError`; `resolve_model(None, "vendor/model")` returns `"vendor/model"` (AC-02).
- `load_api_key()` raises `MissingAPIKeyError` with `OPENROUTER_API_KEY` unset (AC-10 precondition).
- Validators reject: non-JSON text, a missing key, an unknown category, a duplicate `test_id`, and a Java response naming the wrong framework (AC-06, AC-07, AC-11).
- Validators accept a sample valid response for each schema.
- `validate_java_package` accepts `com.testforge.automation` and rejects `Com.Bad`, `com..x`, `1abc`, `com.test-pkg`, and `com.class` (AC-16).
- `apply_java_package` replaces a wrong package line (for example `com.testforge.generated`) with the configured one, and prepends one when it is missing. After the call, each source has exactly one package line (AC-15).
- A mocked `openai` 429 becomes `LLMAPIError` with `status_code == 429` and no key in its text (AC-12).

**Notes (T002 run, 2026-12-09):**
- **Live catalogue check** (`GET https://openrouter.ai/api/v1/models`, 476 models, no key used):
  - Confirmed, all listing `response_format` in `supported_parameters`:
    1. `anthropic/claude-sonnet-5.5`
    2. `anthropic/claude-opus-5.5`
    3. `google/gemini-4-neon`
    4. `deepseek/deepseek-v4.1-flash`
  - **Dropped:** `nvidia/nemotron-3-ultra:free` is not in the catalogue. The nearest live slug is `nvidia/nemotron-3-ultra-550b-a55b:free`, which also does not list `response_format`. I did not substitute it. Decide whether to add it, or use the custom-ID field.
- **Confirmed `DEFAULT_MODELS`:** the four slugs above, in that order (AC-17).
- **Tests:** `tests/test_llm_validation.py`, 64 tests, all passing with `python -m unittest discover -s tests`. OpenRouter is mocked throughout, so no credits were used. `load_dotenv` is patched, so the real `.env` is never read.
- **Dependency note:** openai 3.66.0 depends on `httpx2`, not `httpx`. The tests build SDK error objects with `httpx2`.
- **Not verified live:** a real OpenRouter key was not used. The 401 path is covered by a mocked response only.

---

## T003 — Prompt builders (`prompts/test_prompts.py`)

**Depends on:** T001 (can run in parallel with T002)
**Covers:** FR-2.1, FR-3.1, FR-3.5, FR-3.6, C-03, C-14, C-15, C-18, plan §4.2

- [x] Write `MANUAL_TEST_SYSTEM_PROMPT`: role, the four categories, JSON-only output, the schema from plan §5.1.
- [x] Write `JAVA_POM_SYSTEM_PROMPT`: POM rules from C-11 to C-16, the `Locator` preference order, the schema from plan §5.2, and "do not use the other test framework".
- [x] Implement `build_manual_test_prompt(story, acceptance_criteria)`. Wrap inputs in `<story>` and `<acceptance_criteria>` tags. Pass a blank AC as "(none provided)".
- [x] Implement `build_java_pom_prompt(story, acceptance_criteria, framework, java_package)`. Name the chosen framework and the required `package {java_package};` line explicitly.
- [x] Confirm the module has no imports of `openai`, `streamlit`, `os`, or `dotenv`, and performs no I/O (C-18). Enforced by `PurityTests` in `tests/test_prompts.py`.

**Verify:**
- Both builders return `(str, str)` for normal, blank-AC, and multi-line inputs.
- The TestNG prompt mentions TestNG and forbids JUnit; the JUnit prompt does the reverse (AC-06, AC-07).
- Unit test: `tests/test_prompts.py` asserts the tag wrapping and framework wording.

**Notes (T003 run):**
- **Output key names changed** from `page_source` / `test_source` to `page_class_code` / `test_class_code`, as requested in the T003 brief. Plan §5.2 is amended in Revision 3, and `feature_name` is unchanged. Approval is pending review under C-25.
- **Manual JSON keys stay snake_case** (`test_id`, `expected_result`, ...), as plan §5.1 specifies. The display column names (`Test ID`, `Expected Result`) are applied in `utils/exporter.py` (T004).
- **Injection guard:** any `</story>` or `</acceptance_criteria>` inside user text is rewritten to `[/story]` so it can't close the delimiter early.
- **Wrappers** `generate_manual_test_cases` and `generate_java_pom` are in `services/llm_client.py`. A blank story or invalid package raises before any network call.
- **Tests:** 99 tests pass in total. The T003 additions are `tests/test_prompts.py` (builders and C-18 purity) and `GeneratorWrapperTests` in `tests/test_llm_validation.py`. All use a mocked client.

---

## T004 — Exporters (`utils/exporter.py`)

**Depends on:** T001
**Covers:** FR-2.2, FR-2.4, FR-2.5, FR-3.3, FR-3.4, C-19, plan §4.3

- [x] Define `MANUAL_TEST_COLUMNS` in the specified order.
- [x] Implement `steps_to_cell(steps)` producing numbered lines.
- [x] Implement `manual_cases_to_dataframe(cases)` mapping `test_id` → `Test ID`, `expected_result` → `Expected Result`, and so on.
- [x] Implement `dataframe_to_csv_bytes(df)` with `encoding="utf-8-sig"` and no index.
- [x] Implement `dataframe_to_xlsx_bytes(df)` with a sheet named `Test Cases`, header row, no index, via `openpyxl`, with bold header, frozen header row, and fitted column widths.
- [x] Implement `java_file_names(feature_name)` with the PascalCase check, plus `java_file_bytes`, `java_files`, and `java_bundle_name`.
- [x] Implement `build_java_bundle(feature_name, page_class_code, test_class_code)` using `zipfile.ZipFile` over `io.BytesIO`, with the two entries at the archive root.

**Verify (tests in `tests/test_exporter.py`, no network, no API key):**
- Column names and order equal `MANUAL_TEST_COLUMNS` (AC-03).
- CSV bytes decode with `utf-8-sig`, and a non-ASCII title (for example, `Café — naïve`) round-trips intact (AC-04).
- The XLSX loads with `openpyxl`: sheet name is `Test Cases`, row 1 is the header, row count equals case count (AC-05).
- The zip lists exactly `LoginPage.java` and `LoginTest.java` for feature `Login`, and each entry's bytes equal the input source (AC-08).
- `java_file_names("login")` raises `ValueError` (PascalCase check).

**Notes (T004 run):**
- **39 exporter tests pass** in `tests/test_exporter.py`. The full suite is 138 tests, all passing (the earlier 99 plus these 39). Nothing touches the network.
- **CSV:** BOM verified (`EF BB BF`), decodes with `utf-8-sig`, and round-trips through `csv.reader`, including the multi-line Steps cell and non-ASCII text (AC-04).
- **XLSX:** one sheet named `Test Cases`, header row matches the display columns, one row per case, bold and frozen header, wrapped body, fitted widths (AC-05).
- **Zip:** exactly `LoginPage.java` and `LoginTest.java` at the root, with bytes identical to the individual downloads (AC-08). Archive name `LoginAutomation.zip`.
- **Decisions flagged for review** (recorded in plan Revision 4):
  - Formula-like cells (starting with `= + - @`, tab, or CR) are prefixed with `'` in CSV and XLSX output only. The UI table shows the original text. Without this, openpyxl stores a leading `=` as a formula.
  - CSV uses CRLF line endings.
  - XLSX adds bold and frozen headers, and fitted column widths (min 10, max 60).

---

## T005 — Streamlit UI (`app.py`)

**Depends on:** T002, T003, T004
**Covers:** FR-1.1 to FR-1.4, FR-2.1 to FR-2.5, FR-3.1 to FR-3.4, FR-4.1 to FR-4.5, C-02 to C-04, plan §4.4

- [x] Sidebar: model dropdown (from `DEFAULT_MODELS`), custom model ID input, framework radio (JUnit 5 default), Java package text input (default `com.testforge.automation`, FR-1.5). Show the package error inline when `validate_java_package` raises.
- [x] Main: story text area (required), acceptance criteria text area (optional). Load Sample User Story button added (FR-1.7).
- [x] Initialise every session-state key in plan §4.4 with its default.
- [x] One "Generate Test Suite" action (Revision 5, FR-1.6): run the input checks first (story AC-01, model AC-02, package AC-16). If any fail, block everything. Otherwise call `generate_manual_test_cases` and `generate_java_pom` in one spinner (FR-4.5), storing each result or error separately (FR-4.6).
- [x] Render the manual table (`st.dataframe`), the warnings, and CSV and XLSX download buttons (FR-2.4, FR-2.5).
- [x] Render two top-level tabs: "Manual Test Cases" and "Java Playwright POM". The Java tab has one sub-tab per file, each with `st.code(..., language="java")` and its own `.java` download button.
- [x] Add the **Download ZIP Bundle** button (FR-3.4).
- [x] Render errors with `st.error`. For `MalformedLLMOutputError`, show the FR-4.2 text and the raw output in `st.expander`.
- [x] Confirm `app.py` contains no `import openai`, no prompt text, and no `os.getenv` (C-02, C-03).

**Verify (manual, against a running `streamlit run app.py`):**
- AC-01: empty story → message, no network call (check the server log has no request).
- AC-02: custom ID `badid` → inline error.
- AC-03: valid response → table columns match, in order.
- AC-10: remove `OPENROUTER_API_KEY` → alert names `.env`, page still loads.
- AC-11: force a non-JSON response (for example, a test stub) → FR-4.2 alert, app keeps running.
- AC-13: change the framework after generating → results stay.
- AC-14: click each download button → no new LLM request in the log.
- AC-16: Java package `Com.Bad` → inline error, no request in the log.
- AC-17: dropdown lists only slugs recorded as confirmed in the T002 notes.

**Notes (T005 run):**
- **Automated checks (no network, no credits):** `tests/test_app.py` has 20 tests.
  - 5 AST constitution checks: `app.py` imports only `services.llm_client` and `utils.exporter` (plus streamlit). It has no `openai`, `prompts`, `dotenv`, or `os`, no `.chat`/`.completions`/`getenv`, and no prompt text. The only module-level call is `main()`.
  - 15 headless `streamlit.testing` AppTest smoke tests, with generators and client mocked. They cover AC-01, AC-02, AC-10, AC-11, AC-12, AC-13, AC-14, AC-16, FR-1.7, FR-4.6, and the default model and package passed to the generators.
- **Full suite:** 158 tests, all passing.
- **Live server:** `streamlit run app.py --server.headless true` started, `/_stcore/health` returned HTTP 200, and the server was stopped afterwards.
- **Not covered by automation** (left for the manual pass in T006): clicking download buttons in a real browser, visual layout, and real model output quality.
- **Demo text:** `SAMPLE_STORY` and `SAMPLE_ACCEPTANCE_CRITERIA` are user-story data in `app.py`, not prompt text. They are constants for the FR-1.7 button.
- **Spec changes made first (C-25):** Revision 5 in spec §7 and plan §9 for the single action, the sample button, per-generator errors, and the ZIP label. The plan §4.4 `config_error` key was dropped in favour of a live top-of-page notice.

---

## T006 — Automated checks and end-to-end acceptance

**Depends on:** T002, T003, T004, T005
**Covers:** AC-01 to AC-17, C-23, C-24

- [x] Write `tests/test_llm_validation.py` for the validators, `resolve_model`, `validate_java_package`, and `apply_java_package` (T002 verify items). Use canned JSON; no network.
- [x] Write `tests/test_prompts.py` for the prompt builders (T003 verify items).
- [x] Write `tests/test_exporter.py` for the exporters. Also written: `tests/test_app.py` (T005 AST and AppTest checks). (T004 verify items).
- [x] Run `python -m unittest discover -s tests -v` inside `.venv/`. All tests pass (158).
- [x] Run `python -m compileall -q app.py services prompts utils` with no errors.
- [x] Run one live generation per framework with a real key (manual test cases, JUnit 5 Java, TestNG Java). Save the output to a scratch folder outside the repo, not to `specs/`.
- [x] Open the generated Java files and confirm by reading that they follow C-11 to C-16, and that the TestNG output contains no JUnit imports.
- [x] Walk through AC-01 to AC-17 and record pass/fail for each in a short checklist. Include AC-15: open both downloaded `.java` files and confirm the single package line. Recorded in the T006 notes below.
- [x] **Manual browser check (you):** click each download button, open the CSV and XLSX in Excel, and confirm the layout. Confirmed by the user: downloads and layout work as expected.
- [x] Update `CLAUDE.md` if the folder layout changed during implementation (for example, `tests/`). Reviewed: `tests/` and `specs/` are already listed, and no other layout change was made. `README.md` was added (see T006 notes).

**Verify:**
- All unit tests pass. All AC-01 to AC-17 are marked pass, or any failure is reported with its output.
- No `.env` content, API key, or `.venv/` is staged or committed (C-07).

**Notes (T006 run, 2026-12-09):**
- **Live smoke test** (`anthropic/claude-sonnet-5.5`, short story, three model calls):
  - Manual: 20 cases across all four categories, no warnings, 15.8 s.
  - JUnit 5 Java: 12.9 s. TestNG Java: 13.9 s. Both passed the POM validators and used only the correct framework's imports.
  - Exports: CSV with BOM (20 rows). XLSX with one `Test Cases` sheet (20 data rows). ZIP with exactly `LoginPage.java` and `LoginTest.java`.
- **Compile check:** both generated suites compile with JDK 21 and `-Xlint:all`, with no warnings, against Playwright 1.47.0, JUnit Jupiter API 5.10.2, and TestNG 7.10.2.
- **Model access finding (spec Revision 6):** `deepseek/deepseek-v4.1-flash` returned HTTP 404 ("Model blocked by guardrail ... set by your organization"). A one-token test of all four presets showed that only `anthropic/claude-sonnet-5.5` works on this account. `DEFAULT_MODELS` was reduced to that model, and AC-17 now also requires a successful test request. The T002 catalogue check alone was not enough.
- **Key handling:** the real key value appears in no project file and no smoke-test output. The only key-shaped strings are the fake keys in the tests.
- **Full suite:** 158 tests, all passing.
- **Acceptance walkthrough** (automated = pytest/AppTest/live as noted):
  - AC-01 empty story blocks, no call: PASS (AppTest).
  - AC-02 invalid custom model: PASS (AppTest).
  - AC-03 table columns in order: PASS (automated, live).
  - AC-04 CSV BOM and no mojibake: PASS (automated byte and round-trip checks). Excel opening is the browser check above.
  - AC-05 XLSX sheet and header: PASS (automated, live).
  - AC-06 JUnit imports only: PASS (live, automated).
  - AC-07 TestNG imports only: PASS (live, automated).
  - AC-08 ZIP has two root entries matching the individual files: PASS (live, automated).
  - AC-09 modern locators, no `Thread.sleep`: PASS (live, validator, compile check).
  - AC-10 missing key shows a `.env` notice and no crash: PASS (AppTest).
  - AC-11 malformed output shows the FR-4.2 alert: PASS (AppTest).
  - AC-12 HTTP 429 shows a rate-limit alert without the key: PASS (mocked; no live 429 was observed).
  - AC-13 framework change keeps results: PASS (AppTest).
  - AC-14 reruns and downloads do not call the model: PASS for reruns (AppTest). The browser download click is the manual check above.
  - AC-15 one package line in each file: PASS (live, automated, compile check).
  - AC-16 invalid package blocks with no call: PASS (AppTest).
  - AC-17 presets confirmed, and reachable from this workspace: PASS after Revision 6. Only Sonnet 5.5 is listed.
- **Documentation:** `README.md` added. It covers setup (`.venv`, `requirements.txt`, `.env`), the `streamlit run app.py` launch, the offline tests, and known limitations.
- **Status at the end of T006:** all automated items and the live checks are done. One browser check remains with you (above).

---

## T007 — Runner workspace and execution service (`java_runner/`, `services/test_runner.py`)

**Status:** Done (Revision 7 approved). Stubbed tests pass (30). Full suite passes (188). A real Maven smoke run also passed for both frameworks (see notes).
**Depends on:** T004 (uses `utils.exporter.java_files` for the file bytes)
**Covers:** FR-3.7, FR-5.3, FR-5.4, FR-5.5, FR-5.6, FR-5.7, FR-5.9, plan §3, §4.5, §4.6, AC-18 (validator), AC-19, AC-20, AC-21, AC-22, AC-23, AC-24, AC-25, AC-29, C-07, C-23, C-24, C-27

- [x] Create `java_runner/pom.xml`: Java 21; Playwright 1.47.0; profile `junit5` (default) with JUnit Jupiter 5.10.2; profile `testng` with TestNG 7.10.2; `maven-surefire-plugin` 3.2.5. No source files.
- [x] Implement `validate_target_url(url)` (`http` or `https`, non-empty host, no spaces, valid port).
- [x] Implement `missing_toolchain(mvn_executable)` (`java`, `mvn`) using `shutil.which`.
- [x] Implement `build_workspace(...)`. It creates a new directory, copies `pom.xml`, and writes the two sources with `java_files` to `src/test/java/<package path>/`. It guards the package line.
- [x] Implement `parse_surefire_reports(reports_dir)` with `xml.etree.ElementTree`.
- [x] Implement `run_suite(...)`. It uses `Popen` with an argument list, `start_new_session=True`, one reader thread per stream, a queue so `on_output` runs on the calling thread, the environment allowlist, a deadline with a process-group kill on expiry, a `finally` that kills the group, and the status order from plan §4.5.
- [x] Add `run_generated_suite(...)`. It creates a temporary directory and removes it on exit, including on exceptions (FR-5.9).
- [x] Cap the stored log at `RUN_LOG_MAX_CHARS`, keeping the tail and adding a truncation note.
- [x] Add `tests/test_test_runner.py`. All process tests use a stub `mvn` script passed as `mvn_executable`, so no Maven, network, or API key is needed. Cover: URL validation (AC-18); workspace bytes equal `java_files` and sit at the package path (AC-19); stub passes with XML → PASSED and PASS rows (AC-20); stub writes a failing XML → FAILED with the message (AC-21); stub sleeps → killed, status TIMEOUT, and the child PID is gone (AC-22); lines reach `on_output` before exit, on the calling thread, with stderr marked (AC-23); toolchain missing (AC-24); the stub's environment dump has no `OPENROUTER_API_KEY` (AC-25); a stub that prints `COMPILATION ERROR` with no reports → BUILD_ERROR (AC-29).

**Verify:**
- [x] All `tests/test_test_runner.py` tests pass with no network and no Maven run (C-23). 30 tests, OK.
- [x] The full suite (`python -m unittest discover -s tests`) passes. 188 tests, OK.
- [x] `services/test_runner.py` imports nothing from `app.py` or `streamlit` (C-20). Checked by `RunnerIsolationTests`.

**Notes (T007 run, 2026-12-09):**
- **Real Maven smoke run (outside the repo, scratch folder removed afterwards):** `run_generated_suite` ran the template with JDK 21.0.13 and Maven 3.9.12, using trivial suites with one passing and one deliberately failing test.
  - JUnit 5 (`-Pjunit5`): FAILED, "1 of 2 tests failed or errored". The failing test showed its message. The passing test confirmed that `-Dtestforge.baseUrl` reaches the test JVM.
  - TestNG (`-Ptestng`): FAILED, same counts and messages.
  - The temporary workspace was removed afterwards, and no `mvn` or `java` process was left behind.
  - This closes plan §8 item 7 for Surefire forwarding. The live Playwright browser run is still T009.
- **Repository check:** the template was parsed as XML, and the `Maven` resolution went through Maven Central. No `target/` directory is created in the repository.
- **Not yet verified:** Windows process-tree kill (`taskkill /T`). It is untested in this environment. The cold Maven run was timed under T009 on 2026-12-11 (22.3 s, PASSED, well under the 120-second limit).

---

## T008 — Streamlit UI for execution (`app.py`)

**Status:** Done. Revision 7 approved. The AppTest and AST checks pass (203 tests in the full suite). T009 has not started.
**Depends on:** T005, T007
**Covers:** FR-5.1, FR-5.2, FR-5.5, FR-5.6, FR-5.7, FR-5.8, FR-5.10, FR-5.11, plan §4.4 (session keys and run flow rules), AC-18, AC-20, AC-21, AC-22, AC-23, AC-24, AC-26, AC-27, AC-29, C-02, C-03, C-24, C-27

- [x] Session keys `target_url`, `run_result`, `run_log`, `run_error`, and `run_target_url` are set up with the defaults in plan §4.4. Revision 8 dropped `java_framework`: the run reads `java_result["framework"]`, so there is one source of truth.
- [x] The Run section is shown after a suite exists. Generation clears the run keys (the suite has changed, so the old run is stale).
- [x] In the Java POM tab, the Target URL text input shows the `validate_target_url` error inline.
- [x] The authorisation notice (FR-5.2) is a `st.warning` above the **Run Playwright Tests** button. The button is disabled, with the reason shown, unless a suite exists and the URL is valid.
- [x] On click, `run_generated_suite` runs with the suite's framework. Lines appear live in a `st.status` container, throttled to 0.25 s, with stderr marked `[stderr]`.
- [x] The run summary shows the overall status (PASSED as success; anything else as an error with its reason), a per-test table, and the full log in an expander. The framework and target URL used are shown with the result (FR-5.8).
- [x] Unexpected runner exceptions are shown as an alert, not raised (C-24).
- [x] Download buttons keep `on_click="ignore"`.
- [x] `app.py` has no `subprocess`, `os`, `shutil`, `tempfile`, `threading`, `openai`, or prompt text, and imports only the public API of `services.test_runner`. Checked by AST tests (C-02, C-03, C-27).

**Verify (AppTest, with `services.test_runner.run_generated_suite` and the generators mocked):**
- [x] AC-18: blank and `ftp://` URLs show the error and disable the button. No run starts.
- [x] AC-26: clicking Run makes no call to the LLM generators.
- [x] AC-27: generate with JUnit 5, switch to TestNG, run. The runner receives `framework="JUnit 5"`, and the summary says JUnit 5.
- [x] AC-19 (wiring): the runner receives the target URL, package, feature name, and page and test sources.
- [x] AC-20, AC-21, AC-22, AC-24, AC-29: PASSED, FAILED, TIMEOUT, TOOLCHAIN_MISSING, and BUILD_ERROR each render as specified.
- [x] AC-23: lines from `on_output` appear in the live view, and stderr is marked.
- [x] The full suite passes: 203 tests, OK. `compileall` is clean.

**Notes (T008 run, 2026-12-09):**
- Port 8501 is free. The Streamlit server from the earlier smoke check was still running on all addresses (`*:8501`). My first stop attempt looked only at `127.0.0.1` and reported nothing to stop, so the server was stopped by pid later in this step.
- The `RUN_CAUTION` wording avoids the phrase "you are a". That phrase is one of the prompt-text markers in `test_no_prompt_text_in_app`, and the earlier wording tripped it.
- Not covered by AppTest: real browser rendering of the live log, and a real Maven run from the UI. Both are T009 checks.

---

## T009 — Generated-code contract, live verification, and docs

**Status:** Done (Revision 7 and 8 approved). The full suite passes (214 tests). Live checks ran against headless Chromium. Not measured separately: a cold Maven run (see notes).
**Depends on:** T006, T007, T008
**Covers:** FR-3.7, FR-5 (live checks), AC-18 to AC-29, plan §5.2 rules 10 and 11, plan §8 items 5 to 7

- [x] Update `JAVA_POM_SYSTEM_PROMPT` (in `prompts/` only): the Test class declares `DEFAULT_BASE_URL` with the value `GENERATED_DEFAULT_BASE_URL` (`http://localhost:8080`), reads `System.getProperty("testforge.baseUrl", DEFAULT_BASE_URL)`, and the Page class receives its `Page` and holds no host (FR-3.7). The user prompt does not carry the Target URL. The prompt's target-site rules are numbered 15 to 17, and the output rule is now 18.
- [x] Add §5.2 rules 10 and 11 to `validate_java_pom`, with tests in `tests/test_llm_validation.py` using canned JSON. The rule 11 exception is the single `DEFAULT_BASE_URL` declaration (AC-28). Tests cover a missing property, a wrong or missing fallback declaration, a hardcoded URL in each source, and a URL in a comment.
- [x] Install Playwright Chromium for 1.47.0 once, using the template's CLI route. Command: `cd java_runner && mvn -B -ntp exec:java -e -Dexec.mainClass=com.microsoft.playwright.CLI -Dexec.args="install chromium"`. Result: Chromium 129.0.6668.29 (build 1134) and FFMPEG build 1010, in `~/.cache/ms-playwright`. The duration was not recorded precisely. The install took several minutes, mostly the Chromium download.
- [x] Measure a cold run (empty `~/.m2` for this check) and a warm run. **Done 2026-12-11.** `~/.m2` was not cleared. The cold run used an empty Maven repository in `/tmp/coldrun/m2-cold`, set with `MAVEN_OPTS`, which is on the runner's env allowlist. Cold: PASSED, 22.3 s wall, first output at 2.3 s. Warm: PASSED, 8.3 s wall, first output at 2.0 s. Both are far inside the 120-second limit. `RUN_TIMEOUT_SECONDS` stays at 120, as approved (plan §8 item 6). Details are in `specs/001-spring-rag-agent/validation-results.md` §5.
- [x] Serve a small fixture site on localhost outside the repo. It is a sign-in page at `/login`, with 'Email', 'Password', and 'Sign in', and a POST handler that redirects valid sign-ins to `/dashboard` ('Welcome back') and otherwise re-renders `/login` with 'Invalid email or password'. It lived at `/tmp/testforge-fixture` and was stopped afterwards.
- [x] Generate one suite per framework with a real key (`anthropic/claude-sonnet-5.5`, the updated prompt), then run each against the fixture. Both suites passed validation, including rules 10 and 11. Both runs then PASSED 3 of 3 (see notes, AC-20).
- [x] Break one assertion, or point the run at a page without the form. Expect FAILED with the failure message (AC-21). A closed port gave FAILED with `ERR_CONNECTION_REFUSED` on all three tests. An earlier fixture version also produced genuine FAIL rows with messages (see notes).
- [x] Run with `RUN_TIMEOUT_SECONDS` set low (3 seconds) against the fixture. Expect TIMEOUT, and check that no `java` or `mvn` process remains (AC-22). The result was TIMEOUT after 3 seconds, and no process was left.
- [x] Watch the log while a run is in progress. Confirm the lines appear before the run ends (AC-23). The first line arrived at about 2.7 to 6.6 seconds and the last at 13 to 30 seconds, as recorded below.
- [x] Introduce a syntax error in one generated file in a scratch copy. Expect BUILD_ERROR with the compiler output (AC-29). Live result: BUILD_ERROR, with `COMPILATION ERROR` and the file and line in the log, and no workspace left behind.
- [x] Confirm that `-Dtestforge.baseUrl` reaches the test JVM (plan §8 item 7). Confirmed: the failure messages show the fixture URL (`127.0.0.1:8765`) and the closed-port control (`127.0.0.1:8799`). The fallback `localhost:8080` was not used.
- [x] Update `README.md`: the JDK and Maven requirements, the one-time browser install, the timeout, the authorisation notice, the `testforge.baseUrl` option for downloaded suites, and the limitations. `.gitignore` now ignores `java_runner/target/`.
- [x] Record the AC-18 to AC-29 walkthrough in the T009 notes, with PASS or FAIL for each and the output for any failure.

**Verify:**
- [x] All automated tests pass (the full suite): 214 tests, OK. `compileall` is clean.
- [x] Live results for AC-20 to AC-23, AC-28, and AC-29 are recorded in the T009 notes.
- [x] No API key, `.env` content, or scratch fixture is written into the repository. The logs contain no key-shaped strings. Scratch files are in `/tmp`, outside the repository.

**Notes (T009 run, 2026-12-09):**
- **Live suites (model `anthropic/claude-sonnet-5.5`):** generated with the updated prompt, then run through `run_generated_suite` against the fixture.
  - **JUnit 5, final run:** PASSED, 3 of 3. 13.8 s wall clock, 62 streamed lines, first line at 2.9 s, last at 13.7 s, 23 stderr lines.
  - **TestNG, final run:** PASSED, 3 of 3. 13.4 s, 65 lines, first line at 2.7 s, last at 13.4 s, 26 stderr lines.
  - **Earlier run, before the fixture fix:** FAILED, 2 of 3 passed in each framework. The failing test was "an email without @ keeps the user on the sign-in page". The first fixture version served the error on `/dashboard` and then redirected to `/login?error=1`. That did not match the story, which says the page stays on sign-in. The fixture was corrected to re-render `/login` on a POST, as a real sign-in page does. The generated assertions were not changed. The final runs reused the same generated code.
- **Controls:** closed port gave FAILED, 3 of 3 ERROR (`ERR_CONNECTION_REFUSED`). Three-second timeout gave TIMEOUT. Broken syntax gave BUILD_ERROR.
- **Walkthrough:**
  - AC-18 blank or non-http(s) URL disables Run and starts nothing: PASS (AppTest, validator).
  - AC-19 workspace contains exactly the two generated files at the package path, with the same bytes as the downloads: PASS (stubbed test, live run used it).
  - AC-20 PASSED with one PASS row per test: PASS (live, both frameworks).
  - AC-21 FAILED with a failure message per test: PASS (live; the earlier fixture run gave FAIL rows with messages, and the closed-port control gave ERROR rows).
  - AC-22 TIMEOUT kills the process tree, and no process remains: PASS (live 3-second control, stub test).
  - AC-23 lines stream before the process ends, with stderr marked: PASS (live, first lines at about 3 s, last near the end of each run).
  - AC-24 TOOLCHAIN_MISSING names the tool: PASS (stubbed test, AppTest).
  - AC-25 `OPENROUTER_API_KEY` absent from the child environment: PASS (stubbed environment dump). No key-shaped strings appear in any live log.
  - AC-26 a run makes no LLM call: PASS (AppTest).
  - AC-27 the run uses the framework the suite was generated with: PASS (AppTest).
  - AC-28 generated code reads `testforge.baseUrl` with the `DEFAULT_BASE_URL` fallback, and no other URL literal: PASS (validator tests, and the live generated code reads the property).
  - AC-29 uncompilable code gives BUILD_ERROR with compiler output: PASS (live, stubbed test).
- **Environment:** the Chromium used is 129, build 1134. It is the build Playwright 1.47.0 expects. The cached 1248 and 1255 builds are not used by this version.
- **Not verified:** a Windows process-tree kill; a cold Maven run timed separately; a browser view of the live log in the Streamlit UI (the UI logic is covered by AppTest, and the T006 browser check is still open).

---

## Dependency Summary

```
T001 ──┬──▶ T002 ──┐
       ├──▶ T003 ──┼──▶ T005 ──▶ T006
       └──▶ T004 ──┘
```

T002, T003, and T004 can be worked in parallel once T001 is done.

Revision 7:
- T007 depends on T004.
- T008 depends on T005 and T007.
- T009 depends on T006, T007, and T008.

## Feature Task Index (C-21)

Feature `001-spring-rag-agent` (the `spring-backend/` RAG and agentic backend, plus its Streamlit HTTP integration) uses the `B-` prefix. Its IDs do not collide with the Streamlit tasks T001 to T009 above. The full task list, with file paths, dependencies, and the FR coverage matrix, is in [001-spring-rag-agent/tasks.md](001-spring-rag-agent/tasks.md). Requirement IDs refer to [001-spring-rag-agent/spec.md](001-spring-rag-agent/spec.md).

| Phase | Task IDs | Requirement IDs |
|-------|----------|-----------------|
| Setup | B-001 to B-007 | FR-026, FR-033, C-29, C-31, C-32 |
| Foundational | B-008 to B-016 | FR-012, FR-031, FR-032, FR-035 |
| US1 Ingest (MVP) | B-017 to B-027 | FR-001 to FR-011, FR-034 |
| US2 Search | B-028 to B-032 | FR-012 to FR-015 |
| US3 Grounded chat | B-033 to B-042 | FR-016 to FR-020 |
| US4 Playwright `@Tool` execution | B-043 to B-058 | FR-021 to FR-030 |
| US5 Streamlit HTTP integration | B-059 to B-063 | FR-036 |
| Polish | B-064 to B-070 | FR-032 to FR-035; SC-009 to SC-011 |

Each change made under this feature maps to its B-ID in this index (C-21) and to the requirement IDs above. The B-IDs are checked off in `001-spring-rag-agent/tasks.md` only after their verification items pass (C-22).
