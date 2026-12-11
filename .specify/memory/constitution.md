# TestForge AI Constitution

## Core Principles

### I. Architecture Boundary

- **I.1** `spring-backend/` MUST be a self-contained Maven project at the repository root,
  targeting Java 21 and Spring Boot. Its build file, source, and tests MUST NOT depend on
  Python paths or Python packages.
- **I.2** The Streamlit app and `spring-backend/` MUST NOT share process memory or files. They
  MUST communicate only through an HTTP JSON contract defined in `specs/plan.md`.
- **I.3** The Python rules in `specs/constitution.md` (C-01 to C-27) continue to govern `app.py`,
  `services/`, `prompts/`, and `utils/`. For code inside `spring-backend/`, this constitution
  takes precedence where the two conflict, and only until `specs/constitution.md` is amended
  under its C-25.

Rationale: two stacks in one repository will diverge unless the boundary and the precedence
rules are explicit and reviewable.

### II. Single LLM Gateway

- **II.1** Every chat completion made by `spring-backend/` MUST go through Spring AI's
  OpenAI-compatible chat client configured with base URL `https://openrouter.ai/api/v1`.
- **II.2** The chat model MUST be exactly `anthropic/claude-haiku-5.5`. No other chat model slug
  MAY be used in `spring-backend/`. Fallback models, sidebar overrides, and per-request model
  selection are NOT permitted.
- **II.3** The chat model slug MUST be defined in one configuration property and referenced from
  there. It MUST be confirmed against OpenRouter's live `/api/v1/models` catalogue before the
  first release that calls it.
- **II.4** The embedding model is a separate decision and MUST NOT be assumed to equal the chat
  model. Its slug and vector dimension MUST be declared in `specs/plan.md`.
- **II.5** `OPENROUTER_API_KEY` MUST be read from the environment (or an uncommitted `.env`)
  at startup. It MUST NOT appear in source, committed configuration, logs, HTTP error responses,
  or the child environment of any process started by the backend. The Spring AI client MUST be
  constructed in a single configuration class.

### III. Grounded RAG Pipeline

- **III.1** Chunking is mandatory. Every ingested document MUST be split into chunks with a non-zero overlap. The chunk profile is bound to the active embedding model and MUST be declared in `specs/plan.md`: primary (500-token target, 100-token overlap, non-final chunks 400 to 600 tokens); fallback (200-token target, 40-token overlap, non-final chunks 150 to 250 tokens). A document shorter than the minimum chunk size is stored as one chunk, and the final chunk of a multi-chunk document may be shorter than the minimum. The tokenizer used for counting MUST be declared in `specs/plan.md`.
- **III.2** The vector store MUST be either pgvector or Chroma. The choice MUST be recorded in
  `specs/plan.md` before ingestion is implemented. Changing it requires a spec update first.
- **III.3** Chunk IDs MUST be deterministic. Each ID MUST be derived from a SHA-256 digest over the
  normalized source key, the chunk ordinal, and the chunk text, and formatted as a UUID.
  Ingestion MUST upsert by this ID, so re-running it on unchanged input creates no new vectors and
  no duplicates.
- **III.4** When a source document changes, ingestion MUST delete that source's previous chunks
  that are no longer present, so the store holds no orphaned vectors.
- **III.5** Answers MUST be produced through `QuestionAnswerAdvisor`. The assistant MUST answer
  only from retrieved context. When retrieval returns no chunk that passes the configured
  similarity threshold, it MUST say the knowledge base does not contain the answer and MUST NOT
  answer from model memory. Every response MUST list the source identifiers of the chunks it used.

### IV. Agentic QA Tools

- **IV.1** Playwright DOM inspection and test execution MUST be exposed as Spring AI `@Tool`
  methods. The assistant MUST obtain DOM facts and test results through tool calls, never by
  describing them from memory or from its own earlier output.
- **IV.2** DOM inspection MUST navigate only to hosts on an allowlist declared in configuration.
  It MUST cap the size of the DOM content it returns.
- **IV.3** Test execution MUST enforce the C-27 controls for the Java backend: a new temporary
  workspace removed after the run; no secrets in the child environment; a 120-second timeout that
  kills the whole process tree; and process invocation by argument list with no shell. It MUST be
  the only code path in `spring-backend/` that compiles or runs generated Java.
- **IV.4** Every agent loop MUST have a fixed maximum number of tool calls, set in configuration.
  Tool output returned to the model MUST be bounded in size.
- **IV.5** Tool inputs MUST be validated before use. Tools MUST NOT write outside their temporary
  workspace.

### V. Vertical-Slice Delivery

- **V.1** Work MUST proceed in this slice order: ingest, retrieve, answer, tool. Each slice MUST
  run end to end and pass its verification before the next slice starts.
- **V.2** Each slice MUST map to task IDs in `specs/tasks.md` and requirement IDs in
  `specs/spec.md`, as C-21 requires.
- **V.3** Automated tests for every slice MUST run without network access or an API key. The
  minimum set is: chunk size and overlap bounds; ID stability and re-ingest idempotency; retrieval
  against an in-memory or test store; answering with a stubbed chat model; and tool behavior with a
  stubbed browser and a stubbed process runner.
- **V.4** Live OpenRouter and live Playwright tests MUST be opt-in and excluded from the default
  build. A slice MUST NOT require them to pass.

## Technology and Security Constraints

- The Java toolchain MUST be Java 21. Spring Boot and Spring AI versions MUST be pinned in the
  Maven build file and recorded in `specs/plan.md`. Any version change MUST be recorded there too.
- The backend MUST bind to `127.0.0.1` by default, matching the launcher in `run.sh`. Binding to
  another interface MUST require an explicit configuration flag and a spec update.
- Logs MUST NOT contain API keys or full user-supplied documents.
- Generated Java and Playwright output MUST follow the output standards in C-11 to C-16 of
  `specs/constitution.md` (Page Object Model, locator preference, no fixed-time waits), so that
  both stacks produce the same kind of test code.

## Development Workflow and Quality Gates

- Specs are approved before code. For the backend, `specs/constitution.md`, `specs/spec.md`,
  `specs/plan.md`, and `specs/tasks.md` MUST be approved before a slice starts. Items that
  `specs/plan.md` marks as deferred MUST be resolved before the slice that depends on them starts.
- A slice is complete only when its offline automated tests pass.
- Reviews MUST cite rule IDs (for example, "violates III.3") when a change touches a rule.

## Governance

This constitution supersedes other practices for `spring-backend/`. It does not repeal the
Python/Streamlit rules in `specs/constitution.md`; those remain in force for the Streamlit app.
`CLAUDE.md` remains the runtime development guidance file.

- **Amendments**: proposed as a change to this file with an updated Sync Impact Report, reviewed
  and approved by the project maintainer(s) before merge. An amendment that changes precedence over
  `specs/constitution.md` MUST also be applied there through its C-25 process.
- **Versioning**: MAJOR for removing or redefining a rule so that compliant code would break;
  MINOR for adding a principle or materially expanding a rule; PATCH for wording clarifications.
- **Compliance review**: every plan and every pull request that touches `spring-backend/` MUST
  state which rule IDs it satisfies. Reviewers MUST reject a change that violates a MUST rule
  unless an approved amendment covers it.

**Version**: 1.1.0 | **Ratified**: 2026-12-09 | **Last Amended**: 2026-12-11
