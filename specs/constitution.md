# Constitution — TestForge AI

Status: Approved v1. Amended in Revision 2 (C-09, C-14) and Revision 7 (C-27, new section 7) under C-25.
Scope: Ground rules that every spec, plan, task, and line of code must follow. Rules use MUST / MUST NOT and are numbered so reviews and commits can cite them (for example, "violates C-04").

## 1. Language and UI

- **C-01** The application MUST be written in Python 3 (target: Python 3.14, as recorded in `CLAUDE.md`) and MUST use Streamlit for the user interface.
- **C-02** `app.py` MUST handle UI rendering, user input widgets, and `st.session_state` only.
- **C-03** `app.py` MUST NOT contain prompt strings, prompt templates, or OpenRouter / `openai` API calls. It MUST call into `services/`, `prompts/`, and `utils/`.
- **C-04** UI state that must survive a Streamlit rerun (generated test cases, generated Java, error messages) MUST live in `st.session_state`, not in module-level globals.

## 2. LLM access (OpenRouter)

- **C-05** All LLM calls MUST go through the `openai` Python SDK with `base_url="https://openrouter.ai/api/v1"`.
- **C-06** The API key MUST be read from the `OPENROUTER_API_KEY` environment variable after `load_dotenv()` from `python-dotenv` loads `.env`.
- **C-07** API keys MUST NOT be hardcoded, logged, echoed in the UI, or included in error messages. `.env` MUST remain git-ignored; `.env.example` is the only committed env template.
- **C-08** The OpenAI client MUST be created and used only inside `services/llm_client.py`.
- **C-09** Model identifiers MUST use OpenRouter's `provider/model` slug format and MUST be chosen in the sidebar. No single model may be hardcoded in more than one place. Preset slugs MUST be confirmed against OpenRouter's live `/api/v1/models` catalogue before they are used.
- **C-10** LLM responses that are meant to be structured MUST be parsed and validated against the schemas in `specs/plan.md` before the UI uses them. Unvalidated model output MUST NOT reach the UI or the exporters.

## 3. Java Playwright output standards

- **C-11** Generated Java MUST follow the Page Object Model (POM): one `*Page.java` class that owns locators and page actions, and one `*Test.java` class that owns test methods and assertions.
- **C-12** The Page class MUST locate elements with modern Playwright `Locator` APIs in this order of preference: `getByRole`, `getByLabel`, `getByTestId`. CSS, XPath, or `page.locator(...)` MAY be used only when none of the preferred APIs can identify the element, and the reason MUST be stated in a code comment.
- **C-13** The Page class and the Test class MUST be separate files. They MUST NOT be combined into one source string.
- **C-14** Generated Java MUST declare exactly one `package` line, equal to the Java package the user set in the sidebar (default `com.testforge.automation`, validated per FR-1.5), and MUST import what it uses. Class names MUST be derived from the feature name in PascalCase (`<Feature>Page`, `<Feature>Test`).
- **C-15** The Test class MUST use the framework the user selected: JUnit 5 (`org.junit.jupiter.api.Test`) or TestNG (`org.testng.annotations.Test`). It MUST NOT mix both in one file.
- **C-16** Generated Java MUST NOT contain `Thread.sleep` or fixed-time waits. Waiting MUST rely on Playwright auto-waiting and assertions.

## 4. Module boundaries

- **C-17** `services/` owns external I/O and LLM orchestration: the OpenRouter client, the model call, and response validation (`services/llm_client.py`).
- **C-18** `prompts/` owns prompt text and prompt builders only. It MUST NOT perform I/O, call the network, or read environment variables (`prompts/test_prompts.py`).
- **C-19** `utils/` owns pure data transformation and file-format export: DataFrames, CSV, Excel, `.java` file naming, and zip bundles (`utils/exporter.py`). It MUST NOT call the LLM or Streamlit.
- **C-20** Dependencies flow one way: `app.py` → `services/`, `prompts/`, `utils/`. `prompts/` and `utils/` MUST NOT import `services/` or `app.py`. `services/` MAY import `prompts/`.

## 5. Quality and verification

- **C-21** Every implementation change MUST map to a task ID in `specs/tasks.md` and to requirement IDs in `specs/spec.md`.
- **C-22** Each task MUST be verified with its listed checks before the next task starts.
- **C-23** Exporters and response validators MUST have automated tests that run without network access or an API key.
- **C-24** Failures MUST be shown to the user as clear Streamlit alerts. The app MUST NOT crash on a missing key, malformed model output, or an OpenRouter error.

## 6. Change control

- **C-25** The spec documents in `specs/` are the source of truth. If implementation needs to diverge from a spec, the spec MUST be updated first and re-reviewed.
- **C-26** Python source files MUST NOT be created before `specs/constitution.md`, `specs/spec.md`, `specs/plan.md`, and `specs/tasks.md` have been approved.

## 7. Generated code execution

- **C-27** Generated Java MUST be compiled and run only by `services/test_runner.py`, and only under these controls:
  - It runs in a new temporary workspace, removed after the run (FR-5.9).
  - The child process inherits only the allowlisted environment variables in plan §3. `OPENROUTER_API_KEY` MUST NOT be passed to the child process (C-07).
  - The process group is killed when it exceeds the 120-second run timeout (FR-5.4).
  - Maven is started with an argument list and no shell.
  - No other module, including `app.py`, starts a process to compile or run generated code (C-02, C-03).
