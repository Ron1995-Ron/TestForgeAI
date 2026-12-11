# Implementation Plan: Spring RAG and Agentic Test Generation Backend

**Branch**: `001-spring-rag-agent` (spec directory; no git branch was created) | **Date**: 2026-12-11 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification in [spec.md](./spec.md). Research in [research.md](./research.md). Constitution: `specs/constitution.md` (section 8, C-28 to C-39) and `.specify/memory/constitution.md` (principles I to V).

## Summary

Build `spring-backend/`, a standalone Java 21 Spring Boot service that is the primary RAG and agentic backend for TestForge AI. It exposes three JSON endpoints: `POST /api/ingest` (documents into a Chroma knowledge base), `GET /api/search` (top-K retrieval for verification), and `POST /api/chat` (grounded answers through `QuestionAnswerAdvisor`, and a test-generation agent that calls `@Tool` methods to inspect live pages and run generated Playwright tests). The Streamlit app reaches it over HTTP through a client module in `services/`.

The technical approach rests on five verified decisions (research R-02 to R-11):
- Chat and embeddings both go through OpenRouter's OpenAI-compatible surface, configured through the Spring AI OpenAI starter.
- Chunks come from `TokenTextSplitter` (500-token base) plus a small overlap step that adds 100 tokens.
- Piece IDs are SHA-256-derived UUIDs; Chroma's `upsertEmbeddings` makes re-adds overwrite rather than duplicate.
- A JSON ledger records each source's piece IDs, which is how stale pieces are found, because Chroma cannot list IDs.
- Test execution is a Java port of the Python runner's controls, not a shell wrapper.

## Settled Architectural Constraints

*Moved from `spec.md` on 2026-12-11 at the user's request. These decisions were supplied by the user and checked against artifacts. They constrain the design below.*

1. **Embedding model (C-31)**: Primary `openai/text-embedding-3-small` via OpenRouter, 1536 dimensions. Fallback local ONNX `all-MiniLM-L6-v2`, 384 dimensions, used only if OpenRouter embeddings are unavailable at startup probe. Selected in `application.yml`. A knowledge base is bound to one model and vector size (FR-012).
   - *Status*: primary is listed in OpenRouter's embeddings catalogue (verified). The 1536 size needs one live probe (spike S4).
2. **Vector store (C-33)**: Chroma (`ChromaVectorStore`). Piece identity is a SHA-256 digest over source name, position, and text, formatted as a UUID (FR-005).
   - *Status*: upsert-on-add verified in bytecode; ID listing unavailable, so the ledger exists.
3. **Chunking (C-32)**: `TokenTextSplitter`, 500-token default, 100-token overlap (FR-003).
   - *Status*: `TokenTextSplitter` has no overlap parameter (verified), so the overlap step is ours. Constitution conflict on short pieces was resolved by amending C-32 (approved 2026-12-11; see Open Decisions).
4. **Allowlist (C-35)**: `localhost`, `127.0.0.1`, and hosts configured in `application.yml` (FR-022).
5. **Build structure**: Standalone `spring-backend/pom.xml` on Java 21, Spring Boot, Spring AI. Playwright execution is ported into `@Tool` methods. `java_runner/pom.xml` is not reused at runtime.
6. **Tools and model**: `inspectDom` and `runGeneratedTest` as `@Tool` methods. Chat model `anthropic/claude-haiku-5.5` on OpenRouter, answers through `QuestionAnswerAdvisor`.
   - *Status*: model slug present in the live catalogue (verified 2026-12-11). `QuestionAnswerAdvisor` exists in artifact `spring-ai-vector-store-advisor` 2.0.1 (verified).

## Technical Context

**Language/Version**: Java 21 (toolchain). Local runtime verified: OpenJDK 21.0.13.

**Primary Dependencies**: Spring Boot 4.0.10 (parent); Spring AI BOM 2.0.1 (pinned); `spring-ai-starter-model-openai` (OpenRouter chat and embeddings); `spring-ai-starter-vector-store-chroma`; `spring-ai-vector-store-advisor` (QuestionAnswerAdvisor); `spring-ai-markdown-document-reader`; `spring-ai-pdf-document-reader`; `spring-ai-commons` (TextReader, TokenTextSplitter); `spring-ai-transformers` (fallback only, optional profile); Playwright Java 1.47.0.

**Storage**: Chroma server (vector data, collection `testforge-knowledge`). Local JSON ledger at `./data/ledger.json` (ingestion bookkeeping, written atomically). No relational database.

**Testing**: JUnit 5 with `spring-boot-starter-webmvc-test`; `SimpleVectorStore` and a deterministic fake `EmbeddingModel` for unit tests; fake `ChatModel` for QAA and agent tests; stubbed Playwright page and process runner for tool tests; Testcontainers with a pinned Chroma image for upsert and idempotency tests; live tests gated by an environment flag.

**Target Platform**: Developer workstation, Linux (verified) and Windows. Backend binds to `127.0.0.1`.

**Project Type**: Web service (backend) consumed by an existing Streamlit application.

**Performance Goals**: Ingestion of a 20-page PDF completes within 2 minutes (SC-001). Retrieval (embedding call plus vector search) p95 under 500 ms on the dev machine, or the overrun recorded (spring-ai-rag gate). Chat p95 bounded by the 120-second request deadline.

**Constraints**: Non-streaming responses in v1. Documents up to 10 MB. Top-K 1 to 20, default 5. Tool calls per request up to 10. Test run time limit 120 s. DOM summary up to 32 KB. Test output up to 200 000 characters. No API key in logs, responses, or child processes (C-30, C-35).

**Scale/Scope**: Single user, local deployment. Knowledge base in the low thousands of pieces. No login in v1.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-checked after Phase 1 design (below).*

| Rule | Requirement (abridged) | Status | Evidence |
|------|------------------------|--------|----------|
| C-28 | RAG and agentic functions only in `spring-backend/`; Streamlit reaches them via a `services/` client | PASS | All ingest, retrieval, chat, and tool code is under `spring-backend/`. `services/backend_client.py` is the only Streamlit-side code that calls it. |
| C-29 | Java 21, Spring Boot, Spring AI, Maven; OpenRouter base URL; model exactly `anthropic/claude-haiku-5.5`; one config property; versions pinned; live slug check | PASS | Pins in pom (BOM 2.0.1, Boot 4.0.10). Model in `spring.ai.openai.chat.options.model`. Slug verified live 2026-12-11. Chat client built in one config class. |
| C-30 | Key from env or uncommitted `.env`; never in source, logs, errors, or child env | PASS | `spring.ai.openai.api-key=${OPENROUTER_API_KEY:}`. Child env allowlist in the runner (R-11). |
| C-31 | Embedding model separate from chat; slug and dimension declared in plan | PASS | Declared in Settled Constraints and in the configuration block below. |
| C-32 | Chunk profile bound to the embedding model; non-zero overlap; tokenizer declared | PASS (amended, Revision 9) | Primary 500/100, non-final chunks 400 to 600. Fallback 200/40, non-final 150 to 250. Short-document and final-chunk exception recorded in C-32 and FR-003. |
| C-33 | Chroma or pgvector recorded; deterministic SHA-256 UUID IDs; upsert; delete stale | PASS | Chroma recorded. IDs per R-06. Upsert verified in bytecode. Stale removal via ledger (R-07). |
| C-34 | `QuestionAnswerAdvisor`; answer only from context; abstain below threshold; list sources | PASS, with spikes | Advisor exists (verified). Threshold direction and citation key are verified by spikes S1 and S2 before the answer slice is marked done. |
| C-35 | `@Tool` for DOM and test execution; allowlist; C-27 controls; only runner in backend | PASS, with residual risk | Tool design in R-09 to R-11. Residual network and file access accepted or sandboxed (D-4). |
| C-36 | Fixed tool-call cap; bounded tool output; input validation; no writes outside workspace | PASS | Budget in `ToolContext` (R-09). Output caps in configuration. Validation before any process starts. |
| C-37 | Bind `127.0.0.1`; no shared process memory or files with Streamlit | PASS | `server.address=127.0.0.1`. HTTP only. |
| C-38 | Slice order ingest, retrieve, answer, tool; verify each before next; offline tests; live opt-in | PASS | Slices defined below with per-slice gates. |
| C-39 | Section 8 governs `spring-backend/` on conflict | PASS | Applied in this plan. |
| C-01 to C-04, C-05 to C-09, C-17 to C-20 (Streamlit rules) | Streamlit boundaries and module rules | PASS | Streamlit-side change is limited to `services/backend_client.py` and a UI panel in `app.py` that calls only that client (C-03). |
| C-10, C-11 to C-16 | Structured output validated; generated Java standards | PASS | Generated sources validated server-side before execution (R-11). |
| C-21, C-22 | Each change maps to tasks and FR IDs; checks before next task | PENDING | Mapping is produced by `/speckit-tasks`. |
| C-25, C-26 | Spec updated before divergence; no app source before approval | PASS | Constraints moved from spec to plan. No source files created by this plan. |
| C-27 | Generated Java run only by the Python runner or the backend tool under C-35 | PASS | Backend tool is the designated second runner (C-27 scope note). |

**Gate result**: PASS for all rules. C-32 was amended on 2026-12-11 (Revision 9, approved decision D-2). C-35 carries the demo-use exception approved as D-4.

## Architecture

```text
 Streamlit app (app.py, UI only)
        |  services/backend_client.py  (HTTP JSON, timeouts, error mapping)
        v
 spring-backend  (127.0.0.1:8090)
   web/        IngestController  SearchController  ChatController  ApiErrorHandler
   ingest/     DocumentReaders -> OverlapPrefixSplitter -> PieceIdentity -> IngestionService -> Ledger
   retrieval/  SearchService (VectorStore.similaritySearch)
   chat/       GroundedAnswerService (QuestionAnswerAdvisor, grounding template)
               AgentService (tool-calling ChatClient, budget in ToolContext)
   tools/      PlaywrightTools { inspectDom, runGeneratedTest }
               DomInspector (Playwright, route guard)   GeneratedTestValidator   TestRunner (port of test_runner.py)
   config/     ChatModelConfig (OpenRouter)   VectorStoreConfig (Chroma)   KnowledgeProperties   AllowlistProperties
        |                  |                      |                       |
   OpenRouter (chat +   Chroma server        local JSON ledger      Chromium (Playwright)
   embeddings)                                                       JVM + Maven (runner)
```

Dependency rule (mirrors C-20 for this module): `web` depends on `ingest`, `retrieval`, `chat`. `chat` depends on `retrieval` and `tools`. `tools` depends on nothing above it. `config` is imported only by the composition root and by beans. No package imports `web`.

## Project Structure

### Documentation (this feature)

```text
specs/001-spring-rag-agent/
├── spec.md                  # Feature specification (settled constraints moved out, 2026-12-11)
├── plan.md                  # This file
├── research.md              # Phase 0: decisions R-01 to R-14 with verification status
├── data-model.md            # Phase 1: entities, ledger schema, piece identity rule
├── quickstart.md            # Phase 1: runnable validation scenarios
├── contracts/
│   └── backend-api.yaml     # Phase 1: OpenAPI for /api/ingest, /api/search, /api/chat, errors
├── checklists/
│   └── requirements.md      # Specification quality checklist
└── tasks.md                 # Created by /speckit-tasks (not by this plan)
```

### Source Code (repository root)

```text
spring-backend/
├── pom.xml                              # Standalone Maven build (C-29); versions pinned
├── src/main/java/com/testforge/backend/
│   ├── TestForgeBackendApplication.java
│   ├── config/
│   │   ├── ChatModelConfig.java          # Only class that configures the OpenRouter chat client (C-08, C-29)
│   │   ├── VectorStoreConfig.java        # Chroma store and embedding-identity guard
│   │   ├── RagConfig.java                # QuestionAnswerAdvisor bean and grounding template
│   │   └── KnowledgeProperties.java      # testforge.knowledge.* and testforge.agent.* binding
│   ├── ingest/
│   │   ├── DocumentReaders.java          # Markdown, text, PDF readers; type detection (FR-001, FR-010, FR-011)
│   │   ├── OverlapPrefixSplitter.java    # TokenTextSplitter base plus 100-token overlap prefix (R-05)
│   │   ├── PieceIdentity.java            # SHA-256 to UUID (R-06)
│   │   ├── Ledger.java                   # Atomic JSON ledger (R-07)
│   │   └── IngestionService.java         # Diff, embed-then-upsert, delete stale (FR-004 to FR-009)
│   ├── retrieval/
│   │   └── SearchService.java            # Top-K, score mapping, empty-KB handling (FR-013 to FR-015)
│   ├── chat/
│   │   ├── GroundedAnswerService.java    # QuestionAnswerAdvisor call, citations from RETRIEVED_DOCUMENTS (FR-016 to FR-019)
│   │   ├── AgentService.java             # Tool-calling chat with budget (FR-021, FR-029)
│   │   └── ChatMode.java                 # ANSWER | TEST_GENERATION
│   ├── tools/
│   │   ├── PlaywrightTools.java          # @Tool inspectDom, @Tool runGeneratedTest
│   │   ├── DomInspector.java             # Headless Chromium, route guard, bounded summary (R-10)
│   │   ├── AllowlistGuard.java           # Loopback plus configured hosts (FR-022)
│   │   ├── GeneratedTestValidator.java   # C-11 to C-16 checks before any process (FR-024, FR-025)
│   │   ├── TestRunner.java               # Workspace, env allowlist, timeout tree-kill, Surefire parsing (R-11)
│   │   └── ToolBudget.java               # Per-request counter in ToolContext (R-09)
│   └── web/
│       ├── IngestController.java         # POST /api/ingest (multipart)
│       ├── SearchController.java         # GET /api/search
│       ├── ChatController.java           # POST /api/chat
│       ├── ApiErrorHandler.java          # Fixed error codes, no stack traces (FR-031)
│       └── dto/                          # Request and response records matching contracts/backend-api.yaml
├── src/main/resources/
│   ├── application.yml                   # Configuration below
│   ├── prompts/grounded-qa.st            # Grounding template (untrusted context, abstain sentence)
│   ├── prompts/agent-system.st           # Agent persona and tool rules
│   └── runner-template/pom.xml           # Copy of java_runner/pom.xml (Playwright 1.47.0, JUnit 5, TestNG profiles)
└── src/test/java/com/testforge/backend/
    ├── ingest/                           # Splitter bounds, ID stability, diff logic, all-or-nothing
    ├── retrieval/                        # Top-K bounds, empty KB, score mapping
    ├── chat/                             # Grounded and abstain paths with fake ChatModel
    ├── tools/                            # Allowlist, validator, budget, runner with stubs
    ├── web/                              # Controller and error contract tests
    └── it/                               # Testcontainers Chroma: idempotency, single-file change, mismatch

services/backend_client.py               # Python client for the three endpoints (timeouts, error mapping)
app.py                                    # Adds an ingest, search, and chat panel that calls services/backend_client.py only
```

**Structure Decision**: One new module (`spring-backend/`) beside the existing Python app. Packages follow the RAG pipeline stages so each slice touches one package plus `web`. The Python app changes only in `services/backend_client.py` and a UI panel.

## Configuration (contract)

`spring-backend/src/main/resources/application.yml`. Every key below was checked against the 2.0.1 metadata or is a `testforge.*` key owned by this project.

```yaml
server:
  address: 127.0.0.1
  port: 8090
spring:
  ai:
    openai:
      base-url: https://openrouter.ai/api/v1
      api-key: ${OPENROUTER_API_KEY:}
      chat:
        options:
          model: anthropic/claude-haiku-5.5
        timeout: 60s
      embedding:
        model: openai/text-embedding-3-small
        options:
          dimensions: 1536
        timeout: 60s
    vectorstore:
      chroma:
        client:
          host: http://localhost
          port: 8000
        collection-name: testforge-knowledge
        initialize-schema: true
    retry:
      max-attempts: 2
testforge:
  embedding:
    provider: openrouter          # openrouter | onnx (fallback, explicit only)
    expected-dimensions: 1536     # startup guard against the ledger (FR-012)
  knowledge:
    profiles:
      primary:  { target-tokens: 500, overlap-tokens: 100, min-chunk-tokens: 400, max-chunk-tokens: 600 }
      fallback: { target-tokens: 200, overlap-tokens: 40,  min-chunk-tokens: 150, max-chunk-tokens: 250 }
    max-document-bytes: 10485760  # 10 MB (FR-010)
    default-top-k: 5
    max-top-k: 20
    similarity-threshold: 0.55    # validate in spike S1 before relying on it
    data-dir: ./data
  allowlist:
    hosts: []                     # loopback (localhost, 127.0.0.1) is always allowed
  agent:
    max-tool-calls: 10            # FR-029
    max-dom-bytes: 32768          # FR-023
  runner:
    timeout: 120s                 # FR-027
    max-output-chars: 200000      # FR-028
```

Fallback profile (`onnx`) switches `spring.ai` to the transformers embedding model, sets `expected-dimensions` to 384, and selects the `fallback` chunk profile (D-3 approved: 200-token chunks with 40-token overlap).

## Key Flows

**Ingest (FR-001 to FR-012)**: `POST /api/ingest` (multipart: `file`, optional `sourceName`, optional `docType`) → size and type checks → reader → `OverlapPrefixSplitter` → `PieceIdentity` → ledger diff → embed-then-upsert added pieces → delete removed pieces → atomic ledger write → counts response. Errors map to `UNSUPPORTED_FILE`, `EMPTY_DOCUMENT`, `FILE_TOO_LARGE`, `NO_EXTRACTABLE_TEXT`, `KB_MODEL_MISMATCH`, `EMBEDDING_UNAVAILABLE`.

**Search (FR-013 to FR-015)**: `GET /api/search?q=&k=` → validate `k` in 1 to 20 → `VectorStore.similaritySearch(SearchRequest)` with `topK` and threshold → map `Document.score` (cosine similarity, `1 - distance`) → results ordered by score. Empty store returns an empty list.

**Grounded answer (FR-016 to FR-020)**: `POST /api/chat` with `mode=ANSWER` → `GroundedAnswerService` builds the chat call with `QuestionAnswerAdvisor` (custom `PromptTemplate`, `searchRequest` with `topK` and threshold) → call returns; citations come from `context()[RETRIEVED_DOCUMENTS]` only when the model's answer used them. If no document passes the threshold, the response carries `abstained=true` and an empty `sources` list.

**Agent test generation (FR-021 to FR-030)**: `POST /api/chat` with `mode=TEST_GENERATION`, `targetUrl`, `framework`, `featureName`, `javaPackage` → `AgentService` runs a tool-calling chat with `ToolBudget` in `ToolContext`:
1. `inspectDom(url)`: allowlist check → headless navigation with route guard → bounded accessibility summary.
2. The model writes a Page class and a Test class (C-11 to C-16).
3. `runGeneratedTest(featureName, pageSource, testSource, framework, javaPackage)`: `GeneratedTestValidator` → workspace → template POM → Maven run with 120 s tree-kill → Surefire parse → bounded result.
4. The response carries the two generated sources, the run result, and the list of tool calls made. The budget caps step count at 10 (FR-029).

## Error Handling and Timeouts

| Concern | Control |
|---------|---------|
| Provider hang | `spring.ai.openai.chat.timeout=60s`; embedding timeout 60 s |
| Retry storm | `spring.ai.retry.max-attempts=2` |
| Overall request | 120 s deadline on `/api/chat`; `RUN_TIMEOUT` for tests |
| Provider text leak | `ApiErrorHandler` maps to fixed codes; no provider message or stack reaches the client (FR-031) |
| Missing key | `KEY_MISSING` before any provider call (FR-032); the app keeps running |
| Embedding identity mismatch | `KB_MODEL_MISMATCH` on ingest and search (FR-012) |
| Toolchain missing | `TOOLCHAIN_MISSING` before run; not reported as a test failure |

## Vertical Slices (C-38)

Each slice is complete only when its verification passes, and only then does the next slice start (C-22).

| Slice | Scope | Spec IDs | Verification gate |
|-------|-------|----------|-------------------|
| 1. Ingest | Readers, overlap splitter, identity, ledger, ingest endpoint | FR-001 to FR-012; SC-001 to SC-003 | Unit: piece bounds and overlap, ID stability, diff logic, all-or-nothing on embed failure. Testcontainers: second ingest adds zero; one changed file replaces only its pieces; mismatch guard. Spikes S3, S4 passed. |
| 2. Retrieve | Search service, score mapping, search endpoint | FR-013 to FR-015; SC-004 | Unit: top-K bounds, empty store. Spike S1 passed (threshold direction). Golden retrieval set run (live, opt-in). |
| 3. Answer | QAA bean, grounding template, citations, abstain | FR-016 to FR-020; SC-005, SC-006 | Unit with fake `ChatModel`: grounded path lists sources; abstain path lists none. Spike S2 passed (citation key on `.call()`). |
| 4. Tools | `inspectDom`, `runGeneratedTest`, validator, runner, budget | FR-021 to FR-030; SC-007 to SC-009 | Unit with stubbed page and process: allowlist refusal sends no request, validator rejects bad package, budget stops at 10, tree-kill after timeout. Spikes S5, S6 passed. Live browser test (opt-in). |
| 5. Streamlit integration | `services/backend_client.py`, UI panel | FR-036; SC-010 | Client unit tests with mocked HTTP; backend-down path shows an alert. |

## Spikes (verify before the dependent slice closes)

| ID | Question | Method | Blocks |
|----|----------|--------|--------|
| S1 | Is the Chroma collection cosine, and does `SearchRequest.similarityThreshold` keep the relevant piece and drop the unrelated one? | Testcontainers test with two pieces and a fixed threshold | Slice 2 |
| S2 | Does `QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS` populate on `.call()`? | Fake `ChatModel` test reading `context()` | Slice 3 |
| S3 | Is the overlap prefix counted with the same jtokkit encoding as `TokenTextSplitter`? | Unit test: prefix token count equals 100 for a long segment | Slice 1 |
| S4 | Does `openai/text-embedding-3-small` return 1536 floats via OpenRouter? | One live probe, opt-in | Slice 1 |
| S5 | Are `ToolContext` values scoped per request under concurrent calls? | Two concurrent requests with different budgets | Slice 4 |
| S6 | Is `Page.accessibility().snapshot()` available on Playwright 1.47.0? | Compile and run against a local page | Slice 4 |

## Post-Design Constitution Re-check

Re-check after Phase 1 artifacts:
- C-32 is amended (Revision 9) and PASS. No new violation.
- The `data-model.md` ledger schema stores only IDs, hashes, and labels. No document text is persisted outside the vector store, so C-30 and FR-034 hold.
- `contracts/backend-api.yaml` returns only fixed error codes (FR-031).
- No new gate failures. Result: PASS.

## Complexity Tracking

| Violation or addition | Why needed | Simpler alternative rejected because |
|-----------------------|------------|--------------------------------------|
| Custom `OverlapPrefixSplitter` on top of `TokenTextSplitter` | Stock `TokenTextSplitter` has no overlap (verified). C-32 and FR-003 require overlap. | Keeping no overlap fails FR-003. Pure windowing loses sentence boundaries and the user's chosen splitter. |
| Local JSON ledger | Chroma exposes no way to list a source's piece IDs (verified). Stale pieces need an explicit record. | Scanning all stored pieces for metadata matches is slow and cannot prove absence. A relational table adds a second database for one table. |
| Route guard in addition to host check | A redirect or subresource can reach a non-allowlisted host after the first check. | Checking only the first URL lets redirects bypass the allowlist (C-35). |
| Java port of the Python runner | The backend must be self-contained (spec decision 5) and the Python runner cannot be called from Java without a second process model. | Shelling out to the Python runner would add a Python dependency to the backend and a second place where C-27 controls live. |

## Resolved Decisions (approved 2026-12-11)

- **D-2 (C-32)**: Approved. C-32 Revision 9 allows a short document to be one chunk and a multi-chunk document's final chunk to be short. Non-final chunks keep the 400 to 600 range for the primary profile.
- **D-3 (fallback embedding)**: Approved. The fallback `all-MiniLM-L6-v2` path uses 200-token targets with 40-token overlap (chunks up to 250 tokens, inside the model's 256-token limit). Selected only by explicit configuration.
- **D-4 (residual risk)**: Approved for demo use. Generated test code may run with the operator's OS privileges and unrestricted network and file access on a single local machine. Shared or networked deployment requires a container sandbox first (recorded in C-35).
