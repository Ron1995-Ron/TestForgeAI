# Constitution — TestForge AI

Status: Approved v1. Amended in Revision 2 (C-09, C-14), Revision 7 (C-27, new section 7), and Revision 8 (C-01, C-05, C-07, C-08, C-09, C-26, C-27 scope; new section 8, C-28 to C-39), and Revision 9 (C-32 amended; C-35 demo-use exception) under C-25.
Scope: Ground rules that every spec, plan, task, and line of code must follow. Rules use MUST / MUST NOT and are numbered so reviews and commits can cite them (for example, "violates C-04").
Stack scope: Rules without a qualifier apply to the whole repository. "Streamlit app" rules apply to `app.py`, `services/`, `prompts/`, and `utils/`. Section 8 rules apply to `spring-backend/`, the primary RAG and agentic backend. Where a section 8 rule and a Streamlit-scoped rule conflict for `spring-backend/` code, section 8 governs (C-39). Section 8 mirrors `.specify/memory/constitution.md`.

## 1. Language and UI

- **C-01** The Streamlit application MUST be written in Python 3 (target: Python 3.14, as recorded in `CLAUDE.md`) and MUST use Streamlit for the user interface. The primary RAG and agentic backend MUST be the Java module in `spring-backend/` (section 8).
- **C-02** `app.py` MUST handle UI rendering, user input widgets, and `st.session_state` only.
- **C-03** `app.py` MUST NOT contain prompt strings, prompt templates, or OpenRouter / `openai` API calls. It MUST call into `services/`, `prompts/`, and `utils/`.
- **C-04** UI state that must survive a Streamlit rerun (generated test cases, generated Java, error messages) MUST live in `st.session_state`, not in module-level globals.

## 2. LLM access (OpenRouter)

- **C-05** All LLM calls made by the Streamlit app MUST go through the `openai` Python SDK with `base_url="https://openrouter.ai/api/v1"`. LLM calls made by `spring-backend/` are governed by C-29.
- **C-06** The API key MUST be read from the `OPENROUTER_API_KEY` environment variable after `load_dotenv()` from `python-dotenv` loads `.env`.
- **C-07** API keys MUST NOT be hardcoded, logged, echoed in the UI, or included in error messages. `.env` MUST remain git-ignored; `.env.example` is the only committed env template. This rule applies to both stacks.
- **C-08** In the Streamlit app, the OpenAI client MUST be created and used only inside `services/llm_client.py`. In `spring-backend/`, the Spring AI chat client MUST be constructed only in its gateway configuration class (C-29).
- **C-09** In the Streamlit app, model identifiers MUST use OpenRouter's `provider/model` slug format and MUST be chosen in the sidebar. No single model may be hardcoded in more than one place. Preset slugs MUST be confirmed against OpenRouter's live `/api/v1/models` catalogue before they are used. `spring-backend/` is exempt from the sidebar and single-place rules; its model is fixed by C-29.
- **C-10** LLM responses that are meant to be structured MUST be parsed and validated against the schemas in `specs/plan.md` before the UI uses them. Unvalidated model output MUST NOT reach the UI or the exporters.

## 3. Java Playwright output standards

These rules apply to generated Java output from either stack.

- **C-11** Generated Java MUST follow the Page Object Model (POM): one `*Page.java` class that owns locators and page actions, and one `*Test.java` class that owns test methods and assertions.
- **C-12** The Page class MUST locate elements with modern Playwright `Locator` APIs in this order of preference: `getByRole`, `getByLabel`, `getByTestId`. CSS, XPath, or `page.locator(...)` MAY be used only when none of the preferred APIs can identify the element, and the reason MUST be stated in a code comment.
- **C-13** The Page class and the Test class MUST be separate files. They MUST NOT be combined into one source string.
- **C-14** Generated Java MUST declare exactly one `package` line, equal to the Java package the user set in the sidebar (default `com.testforge.automation`, validated per FR-1.5), and MUST import what it uses. Class names MUST be derived from the feature name in PascalCase (`<Feature>Page`, `<Feature>Test`).
- **C-15** The Test class MUST use the framework the user selected: JUnit 5 (`org.junit.jupiter.api.Test`) or TestNG (`org.testng.annotations.Test`). It MUST NOT mix both in one file.
- **C-16** Generated Java MUST NOT contain `Thread.sleep` or fixed-time waits. Waiting MUST rely on Playwright auto-waiting and assertions.

## 4. Module boundaries (Streamlit app)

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
- **C-26** Application source files in any stack (Python or Java) MUST NOT be created for a feature before `specs/constitution.md`, `specs/spec.md`, `specs/plan.md`, and `specs/tasks.md` have been approved.

## 7. Generated code execution

- **C-27** Generated Java MUST be compiled and run only by `services/test_runner.py` (Streamlit app) or by the test-execution tool in `spring-backend/` (C-35), and only under these controls:
  - It runs in a new temporary workspace, removed after the run (FR-5.9).
  - The child process inherits only the allowlisted environment variables in plan §3. `OPENROUTER_API_KEY` MUST NOT be passed to the child process (C-07).
  - The process group is killed when it exceeds the 120-second run timeout (FR-5.4).
  - Maven is started with an argument list and no shell.
  - No other module, including `app.py`, starts a process to compile or run generated code (C-02, C-03). The `spring-backend/` tool named in C-35 is the only other permitted runner.

## 8. Spring backend (primary RAG and agentic backend)

Mirrors `.specify/memory/constitution.md` principles I to V. Rules C-28 to C-39 apply to `spring-backend/`.

- **C-28** `spring-backend/` MUST be the primary backend for RAG and agentic functions: document ingestion, vector retrieval, grounded answering, and tool-driven QA actions (Playwright DOM inspection and test execution). These functions MUST NOT be implemented in Python. The Streamlit app MAY reach them only through a client module in `services/` that uses the HTTP JSON contract defined in `specs/plan.md`. Existing non-RAG generation (manual test cases and POM generation) stays in the Streamlit app under C-01 to C-27 until a spec moves it.
- **C-29** `spring-backend/` MUST be a Maven project on Java 21 using Spring Boot and Spring AI. Its Spring Boot and Spring AI versions MUST be pinned in the build file and recorded in `specs/plan.md`. Chat completions MUST go through Spring AI's OpenAI-compatible chat client with base URL `https://openrouter.ai/api/v1`, and the model MUST be exactly `anthropic/claude-haiku-5.5`. The slug MUST be defined in one configuration property. Fallback models, sidebar overrides, and per-request model selection are NOT permitted. The slug MUST be confirmed against OpenRouter's live `/api/v1/models` catalogue before the first release that calls it. The Spring AI chat client MUST be constructed in one configuration class only.
- **C-30** `OPENROUTER_API_KEY` MUST be read from the environment or an uncommitted `.env` at startup. It MUST NOT appear in source, committed configuration, logs, HTTP error responses, or any child process environment. Logs MUST NOT contain full user-supplied documents.
- **C-31** The embedding model MUST NOT be assumed to equal the chat model. Its slug and vector dimension MUST be declared in `specs/plan.md`.
- **C-32** Chunking is mandatory. Every ingested document MUST be split into chunks with a non-zero overlap. The chunk profile is bound to the active embedding model and MUST be declared in `specs/plan.md`:
  - Primary profile (`openai/text-embedding-3-small`): target 500 tokens with 100-token overlap. Every chunk except a document's final chunk MUST be 400 to 600 tokens.
  - Fallback profile (`all-MiniLM-L6-v2`, approved 2026-12-11): target 200 tokens with 40-token overlap. Every chunk except a document's final chunk MUST be 150 to 250 tokens, which keeps each chunk within the model's 256-token limit.
  - Exception (approved 2026-12-11): a document shorter than the minimum chunk size MUST be stored as a single chunk, and the final chunk of a multi-chunk document MAY be shorter than the minimum. No other chunk may fall below the minimum.
  - The tokenizer used for counting MUST be declared in `specs/plan.md`.
- **C-33** The vector store MUST be pgvector or Chroma, recorded in `specs/plan.md` before ingestion is implemented. Chunk IDs MUST be deterministic: a SHA-256 digest over the normalized source key, the chunk ordinal, and the chunk text, formatted as a UUID. Ingestion MUST upsert by ID, so re-running it on unchanged input creates no new vectors and no duplicates. When a source document changes, chunks that are no longer present MUST be deleted.
- **C-34** Answers MUST be produced through `QuestionAnswerAdvisor`. The assistant MUST answer only from retrieved context. If no chunk passes the configured similarity threshold, it MUST say the knowledge base does not contain the answer and MUST NOT answer from model memory. Every response MUST list the source identifiers of the chunks it used.
- **C-35** Playwright DOM inspection and test execution MUST be exposed as Spring AI `@Tool` methods. The assistant MUST obtain DOM facts and test results only through tool calls. DOM inspection MUST navigate only to hosts on a configured allowlist and MUST cap the size of the DOM content it returns. Test execution MUST enforce the C-27 controls: a new temporary workspace removed after the run, no secrets in the child environment, a 120-second timeout that kills the whole process tree, and process invocation by argument list with no shell. It MUST be the only code path in `spring-backend/` that compiles or runs generated Java. Demo-use exception (approved 2026-12-11, plan.md D-4): on a single local machine for demonstration, generated test code MAY run with the operator's OS privileges and with unrestricted network and file access. This exception does not cover shared or networked deployment, which requires a container sandbox first.
- **C-36** Every agent loop MUST have a fixed maximum number of tool calls, set in configuration. Tool output returned to the model MUST be bounded in size. Tool inputs MUST be validated before use. Tools MUST NOT write outside their temporary workspace.
- **C-37** `spring-backend/` MUST bind to `127.0.0.1` by default. Binding to another interface requires an explicit configuration flag and a spec update. The backend MUST NOT share process memory or files with the Streamlit app.
- **C-38** Work MUST proceed in slice order: ingest, retrieve, answer, tool. Each slice MUST pass its verification before the next slice starts and MUST map to task IDs in `specs/tasks.md` and requirement IDs in `specs/spec.md` (C-21). Automated tests for each slice MUST run without network access or an API key. Live OpenRouter and live Playwright tests MUST be opt-in and excluded from the default build.
- **C-39** For `spring-backend/` code, section 8 and `.specify/memory/constitution.md` take precedence over Streamlit-scoped rules where they conflict. The C-11 to C-16 output standards still apply to any generated Java the backend produces.
