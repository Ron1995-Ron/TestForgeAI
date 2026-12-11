# Feature Specification: Spring RAG and Agentic Test Generation Backend

**Feature Branch**: `main` (no feature branch created; this spec directory is independent of git branches)

**Created**: 2026-12-11

**Status**: Draft

**Input**: User description: "Build the Spring AI RAG and agentic Playwright test-generation backend in spring-backend/ for TestForge AI, integrated with our existing Streamlit UI via HTTP JSON endpoints."

**Endpoints in scope**: `POST /api/ingest`, `GET /api/search`, `POST /api/chat`

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Ingest project knowledge (Priority: P1)

A QA engineer uploads project knowledge (QA specifications, acceptance criteria, API documentation, and Playwright Page Object references) as markdown, plain text, or PDF files. The system splits each document into searchable pieces and stores them. Uploading an unchanged document again adds nothing. Uploading a changed version replaces the old content.

**Why this priority**: Every other capability depends on the knowledge base. This is the smallest slice that delivers value on its own.

**Independent Test**: Upload one markdown file, one text file, and one PDF. Confirm the response reports how many pieces were stored. Upload the same files again and confirm nothing new is stored.

**Acceptance Scenarios**:

1. **Given** an empty knowledge base, **When** the user ingests a markdown acceptance-criteria file, **Then** the system reports the number of pieces stored and the document's source name.
2. **Given** a document already ingested, **When** the same document is ingested again without changes, **Then** the system reports zero pieces added and zero removed, and the stored piece count is unchanged.
3. **Given** a document already ingested, **When** a revised version with the same source name is ingested, **Then** the system stores only the changed pieces, removes the pieces that no longer exist, and later searches never return text that appears only in the old version.
4. **Given** an unsupported file type or an empty file, **When** it is ingested, **Then** the system rejects it with a clear message and stores nothing.
5. **Given** an image-only PDF with no extractable text, **When** it is ingested, **Then** the system rejects it and says that no text could be read.

---

### User Story 2 - Verify retrieval (Priority: P2)

A QA engineer searches the knowledge base directly to see what the assistant will be given before trusting any chat answer.

**Why this priority**: Retrieval quality is the foundation of grounded answers. Letting users check it in isolation makes problems easy to diagnose.

**Independent Test**: Ingest a known document, search for a phrase from it, and confirm the matching piece appears in the top results.

**Acceptance Scenarios**:

1. **Given** ingested documents, **When** the user searches with a query and no result count, **Then** up to 5 results are returned, each with source name, position in the document, text, and relevance score, ordered most relevant first.
2. **Given** a requested result count between 1 and 20, **When** the user searches, **Then** no more results than requested are returned.
3. **Given** a requested result count below 1 or above 20, **When** the user searches, **Then** the request is rejected with a clear message.
4. **Given** an empty knowledge base, **When** the user searches, **Then** an empty result list is returned with no error.

---

### User Story 3 - Grounded question answering (Priority: P3)

A QA engineer asks a question about a feature. The assistant answers using only the knowledge base and names the sources it used. If the knowledge base does not contain the answer, the assistant says so.

**Why this priority**: Grounding prevents invented requirements from entering the test plan.

**Independent Test**: Ask one question whose answer is in an ingested document and one whose answer is not. The first must cite sources; the second must state that the information is unavailable.

**Acceptance Scenarios**:

1. **Given** a question covered by an ingested document, **When** the user asks it, **Then** the answer is based on that document and lists the source names and piece positions used.
2. **Given** a question not covered by any ingested document, **When** the user asks it, **Then** the assistant states that the knowledge base does not contain the answer, lists no sources, and does not answer from general knowledge.
3. **Given** prior conversation turns supplied by the client, **When** the user asks a follow-up question, **Then** the answer takes those prior turns into account.

---

### User Story 4 - Agentic Playwright test generation (Priority: P4)

A QA engineer asks the assistant to write an automated browser test for a feature and points it at a page. The assistant inspects the live page structure, writes a Page class and a Test class in the selected framework, runs the test, and reports the result. Only approved hosts can be inspected.

**Why this priority**: Tests written against the real page are more likely to run than tests guessed from a story.

**Independent Test**: Request a test for a page served on an allowed local address. Confirm the response contains a page class, a test class, a run result, and a record of the inspection steps taken.

**Acceptance Scenarios**:

1. **Given** a page URL on an allowed host, **When** the user requests a test, **Then** the assistant inspects the page and returns two separate source files, one page class and one test class, for the framework the user selected.
2. **Given** generated test files, **When** the assistant runs the test, **Then** the response includes the outcome (passed, failed, error, or timed out), the test names, and bounded output.
3. **Given** a page URL on a host not in the allowlist, **When** the assistant tries to inspect it, **Then** no request is sent to that host and the user is told which hosts are allowed.
4. **Given** a request that needs more steps than the configured maximum, **When** the limit is reached, **Then** the assistant stops and reports that the limit was reached, along with any partial output.
5. **Given** a test run that exceeds the time limit, **When** the limit is reached, **Then** the run is stopped and reported as timed out.

---

### User Story 5 - Use from the existing Streamlit UI (Priority: P5)

A QA engineer uses the existing Streamlit app to ingest documents, search them, and ask questions or request test generation, without leaving the app.

**Why this priority**: Keeps one familiar interface for the team.

**Independent Test**: From the Streamlit app, ingest a file, run a search, and ask one question. Each step shows a result or a clear error.

**Acceptance Scenarios**:

1. **Given** the backend is running, **When** the user performs an ingest, search, or chat action in the app, **Then** the result appears in the app.
2. **Given** the backend is not reachable, **When** the user performs any of these actions, **Then** the app shows a clear alert and keeps running.

---

### Edge Cases

- What happens when a document is larger than the size limit? It is rejected, and the message states the limit.
- What happens when the same text is ingested under two different source names? Each source keeps its own pieces, and removing one source does not affect the other.
- What happens when a search runs while a document is being re-ingested? Each search returns either the old version or the new version of that document, never a mix of both.
- What happens when the configured embedding model changes after documents were stored? Ingestion and search are refused with a message that the knowledge base must be rebuilt.
- What happens when the embedding service is unavailable during ingestion? Nothing from that document is stored, and the user can retry.
- What happens when the chat model service is unavailable or the key is missing? The user sees a clear error and the service keeps running.
- What happens when a page returns more structure than the inspection cap? The output is truncated and the truncation is stated.
- What happens when generated test code does not compile? The run is reported as an error with bounded compiler output.
- What happens when the browser runtime needed for tests is not installed? The run is reported as an environment error, not as a test failure.

## Requirements *(mandatory)*

### Functional Requirements

**Ingestion**

- **FR-001**: The system MUST accept markdown (`.md`), plain text (`.txt`), and PDF (`.pdf`) files for ingestion.
- **FR-002**: Each ingestion MUST carry a document-type label: QA specification, acceptance criteria, API documentation, Page Object reference, or other. If omitted, the label is "other".
- **FR-003**: The system MUST split each document into pieces of about 500 tokens with about 100 tokens of overlap between consecutive pieces when the primary embedding model is active, and about 200 tokens with about 40 tokens of overlap when the fallback embedding model is active. Piece size and overlap MUST be configurable. A document shorter than the minimum piece size, and the final piece of a longer document, are exempt from the size target (constitution C-32).
- **FR-004**: Each document MUST be identified by a normalized source name. Ingesting a document under an existing source name MUST replace that source's pieces with the new version.
- **FR-005**: Each stored piece MUST have an identity derived from its source name, its position in the document, and its text. The same input MUST always produce the same identity.
- **FR-006**: Re-ingesting unchanged content MUST NOT create new stored pieces or duplicates.
- **FR-007**: When a document changes, the system MUST store only pieces not already present, and MUST remove stored pieces of that source that are no longer present.
- **FR-008**: The ingestion response MUST report the source name and the counts of pieces added, unchanged, and removed.
- **FR-009**: Ingestion MUST be all-or-nothing per document. If any step fails, no partial pieces for that document may remain.
- **FR-010**: The system MUST reject unsupported file types, empty documents, and documents larger than 10 MB, each with a clear message.
- **FR-011**: PDFs without extractable text MUST be rejected with a message stating that no text could be read.
- **FR-012**: The system MUST record which embedding model and vector size built the knowledge base. If the configured embedding model differs from the recorded one, ingestion and search MUST be refused with a message stating that the knowledge base must be rebuilt.

**Search**

- **FR-013**: Search MUST accept a query and an optional result count. The default is 5; the allowed range is 1 to 20.
- **FR-014**: Search results MUST be ordered by relevance and each MUST include source name, position, text, and relevance score.
- **FR-015**: Search MUST return an empty list, not an error, when nothing matches or the knowledge base is empty.

**Chat and grounding**

- **FR-016**: Chat answers MUST be based only on retrieved pieces.
- **FR-017**: When no retrieved piece is relevant enough, the assistant MUST say the knowledge base does not contain the answer and MUST NOT answer from general knowledge. Relevance is decided in two steps (amended 2026-12-11, see plan.md "Abstention and relevance"): a low absolute floor (0.20) removes pieces with no meaningful similarity and skips the model entirely when nothing passes; for the pieces that pass, a strict grounding instruction makes the model abstain when the retrieved text does not answer the question. SC-005 measures this behaviour.
- **FR-018**: Every grounded answer MUST list the sources it used.
- **FR-019**: Chat MUST accept prior conversation turns supplied by the client. The system does not store conversations in this version.
- **FR-020**: Chat MUST use only the single approved chat model. Users MUST NOT be able to select another model.

**Agent and test generation**

- **FR-021**: The assistant MUST obtain page structure only through the page-inspection capability. It MUST NOT describe a page from memory.
- **FR-022**: Page inspection MUST be limited to an allowlist: the loopback addresses `localhost` and `127.0.0.1`, plus the hosts listed in configuration. No request may be sent to any other host.
- **FR-023**: Page inspection output MUST be capped in size. Any truncation MUST be stated in the output.
- **FR-024**: Generated test code MUST be two separate source files, one page class and one test class, for the framework the user selected (JUnit 5 or TestNG). Each file MUST declare one package, and class names MUST derive from the feature name.
- **FR-025**: Generated code MUST prefer role-, label-, or test-id-based element lookups and MUST NOT use fixed-time waits.
- **FR-026**: Test execution MUST run generated code only in a fresh, isolated workspace that is removed afterward.
- **FR-027**: Test execution MUST stop after 2 minutes and report the run as timed out.
- **FR-028**: Test execution MUST return the outcome (passed, failed, error, or timed out), the test names, and bounded output.
- **FR-029**: The assistant MUST stop after a configurable maximum number of tool calls per request. The default is 10.
- **FR-030**: Generated tests and their workspaces MUST NOT have access to the service's API key or other secrets.

**Platform, security, and integration**

- **FR-031**: All endpoints MUST return JSON. Errors MUST include a stable error code and a human-readable message. Internal stack traces MUST NOT be returned.
- **FR-032**: The API key MUST NOT appear in responses, logs, or generated code. A missing key MUST produce a clear error for chat and embedding features, and the service MUST keep running.
- **FR-033**: The service MUST listen only on the loopback address by default.
- **FR-034**: Logs MUST NOT contain full document contents.
- **FR-035**: All automated tests MUST run without network access and without an API key.
- **FR-036**: The Streamlit app MUST provide ingest, search, and chat/test-generation actions that call these endpoints. Backend failures MUST appear as alerts in the app.

### Key Entities

- **Source Document**: A named document with a type label, size, content fingerprint, and last-ingested time.
- **Piece (Chunk)**: A portion of a source document with a stable identity, source name, position, text, and token count.
- **Knowledge Base**: The set of stored pieces, plus the embedding model and vector size that built it.
- **Search Result**: A piece with its relevance score.
- **Chat Turn**: A question, its answer, the sources used, and the mode (grounded answer or test generation).
- **Page Inspection**: The inspected URL, its host, a structure summary, and a truncation flag.
- **Generated Test Set**: A page class, a test class, the framework, the package, and the class names.
- **Test Run**: The outcome, test names, bounded output, and duration.
- **Allowed Host**: A host name and its origin (built-in loopback or configured).

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A 20-page PDF specification can be ingested and searched within 2 minutes of upload.
- **SC-002**: Re-ingesting an unchanged document adds zero new pieces in 100% of trials across 10 documents.
- **SC-003**: After a document is revised, no search for text that appears only in the old version returns it, in 100% of trials.
- **SC-004**: On a benchmark of 30 questions with known answers in the knowledge base, the correct source appears among the top 5 results for at least 90% of questions.
- **SC-005**: On 20 questions the knowledge base cannot answer, at least 95% of responses state that the information is unavailable and cite no sources.
- **SC-006**: 100% of grounded answers list their sources.
- **SC-007**: For 10 benchmark pages on allowed hosts, at least 80% of generated tests compile and run to completion within the time limit.
- **SC-008**: 100% of requests targeting a host outside the allowlist are refused, with no outbound request made.
- **SC-009**: No API key value appears in any response, log entry, or generated file across the test suite.
- **SC-010**: First-time users complete an ingest, then a search, then a question in the Streamlit app within 5 minutes, without help.
- **SC-011**: The automated test suite passes with no network access and no API key.

## Architectural Constraints

The architectural decisions for this feature (embedding model, vector store, chunking, allowlist, build structure, and tools and model) are recorded in [plan.md](./plan.md#settled-architectural-constraints). They constrain the plan and are not user-facing behavior.

## Assumptions

- The deployment is single-user and local. No login is required in this version because the service listens only on the loopback address (FR-033).
- Documents are at most 10 MB. The default result count is 5.
- PDFs contain selectable text. OCR for scanned PDFs is out of scope.
- Chat is a single request and response, not streamed. Conversations are not stored on the server.
- The existing Python manual-test and Page Object generation features are unchanged. This feature adds the knowledge base, search, grounded chat, and agent endpoints only (C-28).
- Test execution requires a Java runtime, Maven, and a browser runtime on the machine. The service does not install them; a missing runtime is reported as an environment error.
- Generated tests run only against allowed hosts.
- Page inspection captures the rendered structure of the page, not screenshots.
- The tool-call limit defaults to 10 per request and the test-run time limit to 2 minutes; both are configurable.
