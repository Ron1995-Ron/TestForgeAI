# Research: Spring RAG and Agentic Test Generation Backend

**Feature**: 001-spring-rag-agent | **Date**: 2026-12-11 | **Plan**: [plan.md](./plan.md)

Each decision below was checked against local or published artifacts on 2026-12-11. Facts marked
**verified** were read from the Spring AI 2.0.1 jars (javap, configuration metadata) or from the
live OpenRouter catalogue. Items marked **verify in spike** are scheduled as the first task of
implementation because they depend on runtime behavior that a jar listing cannot prove.

---

## R-01 Framework line

- **Decision**: Spring AI BOM `2.0.1` (pinned, matching the jars the skills were verified against).
  Spring Boot parent `4.0.10`, the latest 4.0.x patch on Maven Central at the research date.
  Java 21 toolchain (local `openjdk 21.0.13`, Maven `3.9.12`).
- **Rationale**: Spring AI 2.0.x requires Boot 4; pinning the verified 2.0.1 avoids API drift. A newer
  2.0.x patch (2.0.3 exists) may be adopted after re-running the verification script.
- **Alternatives**: Spring AI 2.1.0 (RC/milestone-era artifacts, not chosen); Spring AI 1.1.x (has
  `QuestionAnswerAdvisor` in core, but mixes lines with the 2.x skills and is out of date).

## R-02 Chat model via OpenRouter

- **Decision**: `spring-ai-starter-model-openai` with
  `spring.ai.openai.base-url=https://openrouter.ai/api/v1` and
  `spring.ai.openai.chat.options.model=anthropic/claude-haiku-5.5`.
- **Verified**: the property key `spring.ai.openai.chat.options.model` exists in the 2.0.1 autoconfigure
  metadata; `spring.ai.openai.base-url` and `spring.ai.openai.chat.base-url` exist. The slug
  `anthropic/claude-haiku-5.5` is present in OpenRouter's live `/api/v1/models` catalogue (474 models
  listed on 2026-12-11; this satisfies constitution C-29's slug check).
- **Rationale**: OpenRouter exposes an OpenAI-compatible surface, so the OpenAI starter is the
  supported route for Spring AI. Model is in one property (C-29).
- **Alternatives**: a provider-specific Anthropic starter (would bypass OpenRouter, violating C-29).

## R-03 Embedding model

- **Decision (primary)**: `openai/text-embedding-3-small` via OpenRouter, using the OpenAI starter:
  `spring.ai.openai.embedding.model=openai/text-embedding-3-small` and
  `spring.ai.openai.embedding.options.dimensions=1536`.
- **Verified**: `spring.ai.openai.embedding.model` and `spring.ai.openai.embedding.options.dimensions`
  exist in the 2.0.1 metadata. The slug is listed in OpenRouter's **embeddings** catalogue
  (`/api/v1/embeddings/models`, context 8192). It is absent from the chat catalogue, which is expected;
  the two catalogues are separate.
- **Dimension source**: 1536 is OpenAI's documented output size for this model. **Verify in spike**
  with one live embedding call that returns a 1536-length vector.
- **Fallback**: local ONNX `all-MiniLM-L6-v2` (384 dimensions) through `spring-ai-transformers`
  (artifact present in the 2.0.1 BOM). Used only if the probe in the primary path fails at startup,
  and only by explicit configuration.
- **Fallback chunk profile (resolved, D-3)**: the sentence-transformers release of all-MiniLM-L6-v2 has a documented maximum
  sequence length of 256 tokens (OpenRouter lists 512 for its hosted copy). The fallback profile uses
  200-token targets with 40-token overlap, so pieces stay at or below 250 tokens.
- **Rationale**: keeps the embedding model separate from the chat model (C-31) and records its
  identity in the ledger (FR-012).

## R-04 Vector store: Chroma with upserts

- **Decision**: `spring-ai-starter-vector-store-chroma` with a Chroma server (Docker image pinned at
  implementation time). Properties: `spring.ai.vectorstore.chroma.client.host`,
  `...client.port`, `...collection-name`, `...tenant-name`, `...database-name`,
  `...initialize-schema`.
- **Verified (bytecode)**: `ChromaVectorStore.doAdd` calls `ChromaApi.upsertEmbeddings`, so adding a
  document whose ID already exists overwrites it. Re-adding a piece therefore cannot create a duplicate.
  `doDelete(List<String>)` deletes by ID. The class exposes no method that lists stored IDs for a
  source (its public surface is `doAdd`, `doDelete`, `doSimilaritySearch`), which is why the plan keeps
  a ledger (R-07).
- **Verified (bytecode)**: search results carry `Document.score = 1 - distance`, with the raw distance in
  metadata key `DocumentMetadata.DISTANCE`.
- **Verify in spike**: (a) the collection's distance metric is cosine, so `1 - distance` is cosine
  similarity; (b) the direction in which `SearchRequest.similarityThreshold` is applied to that score.
  A test with one relevant and one unrelated piece must confirm that the threshold keeps the relevant
  piece and drops the unrelated one.
- **Alternatives**: pgvector (also allowed by C-33; rejected here because the decision is Chroma).

## R-05 Chunking: TokenTextSplitter plus overlap

- **Decision**: `TokenTextSplitter` with `chunkSize=500` produces boundary-aware base segments. A small
  `OverlapPrefixSplitter` (our code) then prepends the last 100 tokens of segment *i-1* to segment *i*.
  Resulting piece length is up to 600 tokens; the overlap is exactly 100 tokens whenever the previous
  segment holds at least 100 tokens.
- **Verified**: `TokenTextSplitter` has no overlap parameter. Its constructors are
  `(int chunkSize, int minChunkSizeChars, int minChunkLengthToEmbed, int maxNumChunks, boolean keepSeparator, List<Character> punctuationMarks)`
  and encoding-based variants. The default encoding is held in `DEFAULT_ENCODING_TYPE`; the token
  counter is jtokkit (`com.knuddels.jtokkit`). Overlap therefore cannot be configured on the stock
  splitter, and the plan adds the overlap step rather than changing the size.
- **Verify in spike**: that the prefix is computed with the same jtokkit encoding that
  `TokenTextSplitter` uses (`CL100K_BASE` by default), so the 100-token count is correct.
- **Rejected alternative**: pure sliding windows (exact 500/100, implemented ourselves). It splits
  mid-sentence and gives up the boundary-aware base the user asked to keep. Recorded as the fallback
  if the spike shows prefix pieces hurt retrieval.
- **Constitution (resolved, D-2)**: C-32 Revision 9 permits a single chunk for short documents and a short
  final chunk. Non-final chunks must still meet the profile's range; the splitter tasks enforce this with a
  packing step.

## R-06 Deterministic piece identity

- **Decision**: `pieceId = uuidV8( SHA-256( normalizedSourceKey || 0x1F || position || 0x1F || text ) )`,
  where the first 16 bytes of the digest are used and the version nibble is set to 8 (custom UUID,
  RFC 9562). `normalizedSourceKey` is the lower-cased, trimmed source name.
- **Rationale**: matches FR-005 and C-33. Position is part of the identity, so a document whose text
  shifts is treated as new pieces plus removed old pieces, which FR-007 allows. Separator bytes prevent
  ambiguous concatenation.
- **Alternatives**: `UUID.nameUUIDFromBytes` (MD5, rejected: the constitution requires SHA-256).

## R-07 Ingestion ledger (the "what is stored" record)

- **Decision**: a JSON ledger file at `${testforge.knowledge.data-dir}/ledger.json`, written atomically
  (temp file, then move). It records the embedding model and dimension, and for each source its
  content SHA-256, document type label, and the list of piece IDs it currently owns.
- **Rationale**: Chroma cannot enumerate a source's IDs (R-04), so a stale-piece diff needs an
  explicit record. The ledger also enforces FR-012 (embedding identity).
- **Ingestion algorithm** (per document, single writer):
  1. Read and normalize; compute content SHA-256.
  2. Split and compute desired pieces and IDs.
  3. `added = desired - ledger[source]`, `removed = ledger[source] - desired`, `unchanged = intersection`.
  4. Embed and upsert `added` in one `VectorStore.add` call. An embedding failure stops here with nothing
     written (FR-009).
  5. Delete `removed` by ID.
  6. Update the ledger for this source and write it atomically.
  A crash between steps 4 and 6 leaves the ledger on the old state. The next run recomputes the same
  diff and removes any orphan through `removed`, because orphans are still in the ledger.
- **Alternatives**: a relational bookkeeping table (preferred by the pgvector skill). Rejected because
  the vector store here is Chroma and a second database adds deployment weight for one small table.

## R-08 Grounded answers: QuestionAnswerAdvisor

- **Decision**: `QuestionAnswerAdvisor` (user's choice, and constitution III.5), with a custom
  `PromptTemplate`.
- **Verified**: the class exists in artifact `spring-ai-vector-store-advisor` (2.0.1) under
  `org.springframework.ai.chat.client.advisor.vectorstore`. Its builder offers `searchRequest`,
  `promptTemplate`, `order`, `scheduler`, `protectFromBlocking`. The constants are
  `RETRIEVED_DOCUMENTS = "qa_retrieved_documents"` (citations) and `FILTER_EXPRESSION`. The default
  template uses placeholder `{question_answer_context}`. Note: the `spring-ai-rag` skill's architecture
  note lists `QuestionAnswerAdvisor` as searching on the raw user text. This is a known limitation for
  follow-up questions and is measured in the golden set (SC-004).
- **Citations**: read `ChatClientResponse.context().get(QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS)` in
  the service layer. **Verify in spike** that the key is populated on the non-streaming `.call()` path.
- **Abstain behavior**: the default template already says "if the answer is not in the context, inform
  the user", but it is not strict enough for FR-017. The custom template adds the untrusted-context
  rule, a required abstain sentence, and a rule against using general knowledge.
- **Alternatives**: `RetrievalAugmentationAdvisor` (2.x RAG recommendation). Rejected for v1 because
  the spec and constitution name `QuestionAnswerAdvisor`; it can replace it later through one bean.

## R-09 Agent tools and the tool-call budget

- **Decision**: a `PlaywrightTools` component with two `@Tool` methods: `inspectDom` and
  `runGeneratedTest`. A per-request `ToolContext` carries a budget counter, and each tool decrements it.
  At zero, a tool returns a "budget exhausted" result instead of executing, and the agent stops.
- **Verified**: `org.springframework.ai.tool.annotation.Tool` (`name`, `description`, `returnDirect`,
  `resultConverter`) and `org.springframework.ai.chat.model.ToolContext` (`getContext(): Map<String,Object>`)
  exist in the 2.0.1 jars.
- **Verify in spike**: that `ToolContext` values reach the tool method for each request, so the budget
  is per request and not shared across concurrent requests.
- **Rationale**: FR-029 needs a hard cap, and a counter in the tool itself is simpler and more
  dependable than relying on the provider's loop limits.

## R-10 Live DOM inspection (`inspectDom`)

- **Decision**: Playwright Java `1.47.0`, the same version as `java_runner/pom.xml` (artifact verified on
  Maven Central). Headless Chromium. The URL host must be on the allowlist (FR-022) before any request
  is sent. Every browser request is also checked through a route handler, so a redirect or subresource
  to a non-allowlisted host is aborted. The result is a bounded accessibility-oriented summary: roles,
  accessible names, labels, and test IDs for interactive elements, capped at 32 KB, with a truncation
  notice.
- **Rationale**: the allowlist check on the first URL alone does not stop a redirect to another host, so
  the route check is required.
- **Allowlist defaults**: `localhost` and `127.0.0.1` always; hosts in `testforge.allowlist.hosts` in
  `application.yml` (empty by default).
- **Spike S6 result (2026-12-11): FAIL. The fallback below is used.** `com.microsoft.playwright.Page` in `playwright-1.47.0.jar` has no `accessibility()` method, and no `Locator.ariaSnapshot()` either (checked with `javap`). The summary is therefore built by a `page.evaluate` walk over roles, accessible names, labels, and test IDs. Original check: that `Page.accessibility().snapshot()` is available on 1.47.0 (it was to be used for the
  summary); if not, fall back to a `page.evaluate` walk over roles and labels.

## R-11 Test execution (`runGeneratedTest`), ported from the Python runner

- **Decision**: port `services/test_runner.py` to Java with the same controls, not a shell wrapper:
  - Validate the page and test sources before any process starts: exactly one `package` line equal to
    the requested package; class names PascalCase and derived from the feature; no `Thread.sleep`; the
    framework matches the requested one (C-11 to C-16). Failures are returned as a `BUILD_ERROR`-style
    validation result with no workspace created.
  - New temporary workspace per run, removed afterward (FR-026).
  - Template POM copied from `spring-backend/src/main/resources/runner-template/pom.xml`, a copy of
    `java_runner/pom.xml` with the same Playwright and framework versions. `java_runner/pom.xml` is not
    referenced at runtime.
  - Child environment built from an allowlist (PATH, HOME, JAVA_HOME, TMPDIR, PLAYWRIGHT_BROWSERS_PATH,
    and similar). No `OPENROUTER_API_KEY` or other secret (FR-030, C-35).
  - `ProcessBuilder` with an argument list and no shell. The process tree is destroyed after 120 seconds
    (`ProcessHandle.descendants()`) (FR-027).
  - Output bounded to 200 000 characters. Surefire XML is parsed to per-test outcomes (FR-028).
  - Toolchain check (`java`, `mvn` on PATH) before starting; a missing tool is reported as an environment
    error, not a test failure (edge case in the spec).
- **Residual risk (accepted for demo use, D-4)**: generated code runs with the user's OS privileges. The controls
  above limit secrets and time, not network or file access. Acceptable for the local single-user
  deployment in the spec; a container sandbox is needed before any shared deployment.

## R-12 Timeouts, retries, and error codes

- **Decision**: `spring.ai.openai.chat.timeout=60s` and `spring.ai.openai.embedding.timeout=60s`
  (keys verified in the 2.0.1 metadata). Retry cap `spring.ai.retry.max-attempts=2`, following the
  spring-ai skill. Overall request deadline 120 s for `/api/chat`. Fixed error codes: `KEY_MISSING`,
  `MODEL_UNAVAILABLE`, `EMBEDDING_UNAVAILABLE`, `KB_MODEL_MISMATCH`, `UNSUPPORTED_FILE`,
  `EMPTY_DOCUMENT`, `FILE_TOO_LARGE`, `NO_EXTRACTABLE_TEXT`, `HOST_NOT_ALLOWED`, `RUN_TIMEOUT`,
  `TOOLCHAIN_MISSING`, `VALIDATION_FAILED`, `INVALID_REQUEST`, `INTERNAL_ERROR`.
- **Rationale**: no provider text or stack traces reach the client (FR-031).

## R-13 Transport and security posture

- **Decision**: synchronous (non-streaming) responses in v1, per the spec assumption. Bind
  `server.address=127.0.0.1` (FR-033, C-37). No application login in v1 (spec assumption). Logs record
  counts, source names, and error codes; never document text, embeddings, or the key (FR-034).
- **Verify in spike**: Spring AI's `@Tool` method calls with Boot 4 web MVC are covered by the existing
  tool-calling tests; no streaming path is needed.

## R-14 Test strategy

- **Decision**: unit tests with `SimpleVectorStore` and a deterministic fake `EmbeddingModel`; a fake
  `ChatModel` for QAA and agent tests; a stubbed Playwright page and a stubbed process runner for tool
  tests. Testcontainers (Chroma image, pinned) for the upsert and idempotency tests. Live OpenRouter and
  live Playwright tests are opt-in behind an environment flag (C-38, FR-035).
- **Rationale**: C-38 requires slice tests to run without network or key.

---

## Resolved decisions (approved 2026-12-11)

- **D-1**: `QuestionAnswerAdvisor` exists in 2.0.1 (artifact `spring-ai-vector-store-advisor`). No design change.
- **D-2**: C-32 amended (Revision 9). Short documents and a short final chunk are exempt from the 400-token minimum.
- **D-3**: Fallback chunk profile is 200-token targets with 40-token overlap.
- **D-4**: Generated test execution accepted for single-machine demo use. Shared deployment needs a container sandbox.
