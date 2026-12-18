# Quickstart: Validating the Spring RAG and Agent Backend

**Feature**: 001-spring-rag-agent | **Plan**: [plan.md](./plan.md) | **Contract**: [contracts/backend-api.yaml](./contracts/backend-api.yaml)

This guide runs each user journey end to end. It proves the slices in plan.md, in order. Do not start a
slice until the one before it has passed.

## Prerequisites

| Item | Check |
|------|-------|
| Java 21 | `java -version` reports 21 |
| Maven 3.9+ | `mvn -v` |
| Docker (for Chroma) | `docker compose version` |
| Chromium for Playwright | Installed by the Playwright CLI on first run (see the run step) |
| OpenRouter key | `OPENROUTER_API_KEY` set in the environment or in an uncommitted `.env` |
| Network (live checks only) | Offline tests need none (C-38) |

## 1. Offline test suite (no key, no network)

From `spring-backend/`:

```bash
mvn -B test
```

**Expected**: all unit tests pass. They cover splitter bounds and overlap, piece ID stability, ledger diff, all-or-nothing on embed failure, grounded and abstain paths with a fake chat model, allowlist refusal, validator rules, budget limit, and runner behavior with stubs.

Gate for slice 1 (structure): the splitter and identity tests pass.

## 2. Start the vector store

From the repository root:

```bash
docker run -d --name testforge-chroma -p 8000:8000 -v testforge-chroma-data:/data chromadb/chroma:<pinned-tag>
```

The image tag is pinned in `spring-backend/pom.xml` at implementation time (research R-04).

**Expected**: `curl -s http://localhost:8000/api/v2/heartbeat` returns a heartbeat JSON (verify the path against the pinned image).

## 3. Start the backend

```bash
export OPENROUTER_API_KEY=...          # never commit this value
cd spring-backend
mvn -B spring-boot:run
```

**Expected**: the service listens on `127.0.0.1:8090`. A startup log line states the embedding model and vector size. It never prints the key.

Confirm loopback binding: connecting from another interface fails (FR-033).

## 4. Slice 1: ingest (FR-001 to FR-012)

Create a sample knowledge pack under a scratch directory (not in the repo):

- `login-acceptance.md`: acceptance criteria for a login page.
- `login-api.txt`: plain-text API notes.
- `login-spec.pdf`: a text-based PDF (an image-only PDF is used for the rejection check).

Ingest the markdown file:

```bash
curl -s -X POST http://127.0.0.1:8090/api/ingest \
  -F "file=@login-acceptance.md" -F "docType=ACCEPTANCE_CRITERIA"
```

**Expected**: `200`, JSON with `added > 0`, `unchanged = 0`, `removed = 0`, `embeddingModel = openai/text-embedding-3-small`.

Ingest the same file again:

```bash
curl -s -X POST http://127.0.0.1:8090/api/ingest -F "file=@login-acceptance.md"
```

**Expected**: `added = 0`, `removed = 0`, `unchanged` equals the first run's `pieceCount`. SC-002.

Edit one paragraph in `login-acceptance.md` and ingest again. **Expected**: `added` and `removed` are both small and equal to the changed pieces; `unchanged` covers the rest. Searching for the old paragraph returns nothing from the old text (SC-003, verified in step 5).

Negative checks:

| Input | Expected code |
|-------|---------------|
| `notes.docx` | `400 UNSUPPORTED_FILE` |
| Empty `.txt` | `400 EMPTY_DOCUMENT` |
| 11 MB file | `413 FILE_TOO_LARGE` |
| Image-only PDF | `400 NO_EXTRACTABLE_TEXT` |

Gate for slice 1: all of the above behave as shown, and the ledger at `./data/ledger.json` lists the source with the expected piece IDs.

Spikes to pass here: **S3** (overlap prefix token count is 100) and **S4** (embedding returns 1536 floats; confirm with one live probe).

## 5. Slice 2: retrieve (FR-013 to FR-015)

```bash
curl -s "http://127.0.0.1:8090/api/search?q=account+lockout+after+failed+logins&k=3"
```

**Expected**: `200`, up to 3 results, highest `score` first. Each result has `source`, `position`, `text`, `score`.

Bounds:

| Request | Expected |
|---------|----------|
| `k=0` | `400 INVALID_REQUEST` |
| `k=21` | `400 INVALID_REQUEST` |
| query with no match | `200`, `results: []` |

Gate for slice 2: spike **S1** passes. Run one test with a relevant and an unrelated piece at the configured threshold; the relevant piece is kept and the unrelated one is dropped. If the direction is inverted, fix it before accepting the slice.

Golden retrieval check (live, opt-in): hit rate at top 5 is at least 0.90 on 30 benchmark questions (SC-004).

## 6. Slice 3: grounded answers (FR-016 to FR-020)

Answerable question:

```bash
curl -s -X POST http://127.0.0.1:8090/api/chat -H 'Content-Type: application/json' \
  -d '{"message":"How many failed logins lock the account?"}'
```

**Expected**: `200`, `abstained: false`, `answer` based on the ingested text, `sources` listing `login-acceptance.md` with position. Spike **S2** passes here: the `sources` list is populated from `RETRIEVED_DOCUMENTS`.

Unanswerable question:

```bash
curl -s -X POST http://127.0.0.1:8090/api/chat -H 'Content-Type: application/json' \
  -d '{"message":"What is the refund policy for annual plans?"}'
```

**Expected**: `200`, `abstained: true`, `sources: []`, and an answer that says the knowledge base does not contain the information. It never supplies a number or policy from general knowledge (FR-017).

Follow-up with history:

```bash
curl -s -X POST http://127.0.0.1:8090/api/chat -H 'Content-Type: application/json' \
  -d '{"message":"And after how many minutes does it unlock?","history":[{"role":"user","content":"How many failed logins lock the account?"},{"role":"assistant","content":"Three failed logins lock the account."}]}'
```

**Expected**: the answer reflects the prior turn. Retrieval uses the latest message (research R-08 known limitation). The golden set measures this (SC-004).

Gate for slice 3: unit tests with a fake chat model pass for grounded and abstain paths; the live answerable and unanswerable checks above pass; SC-005 and SC-006 are measured on the golden set (live, opt-in).

## 7. Slice 4: agentic test generation (FR-021 to FR-030)

Serve a small test page on loopback (any static server on `127.0.0.1:<port>`), then:

```bash
curl -s -X POST http://127.0.0.1:8090/api/chat -H 'Content-Type: application/json' \
  -d '{"mode":"TEST_GENERATION","message":"Write a test that signs in with a valid account and checks the dashboard heading.","targetUrl":"http://127.0.0.1:8080/login.html","framework":"JUNIT5","featureName":"login","javaPackage":"com.testforge.automation"}'
```

**Expected**: `200`, `toolCalls` includes one `inspectDom` with outcome `OK`, `generatedTests` has `pageSource` and `testSource` (two separate files, one `package` line each, class names `LoginPage` and `LoginTest`), and `testRun.outcome` is one of the defined values. The test source uses no `Thread.sleep` (C-16).

Refusal check (no request should reach the host):

```bash
curl -s -X POST http://127.0.0.1:8090/api/chat -H 'Content-Type: application/json' \
  -d '{"mode":"TEST_GENERATION","message":"Test the homepage","targetUrl":"https://example.com/","framework":"JUNIT5","featureName":"home"}'
```

**Expected**: `403 HOST_NOT_ALLOWED` with `allowedHosts: ["localhost","127.0.0.1"]`. Confirm in the backend log that no outbound connection to `example.com` was made (FR-022, SC-008).

Validation check: a `pageSource` with two `package` lines is rejected with `422 VALIDATION_FAILED` before any workspace is created.

Gate for slice 4: unit tests with stubs pass (allowlist, validator, budget at 10, tree-kill after the time limit); spikes **S5** (per-request budget under concurrency) and **S6** (accessibility snapshot on 1.47.0) pass; the live run above completes.

## 8. Slice 5: Streamlit integration (FR-036)

Start the Streamlit app as usual (`./run.sh`). In the new panel:
1. Upload a markdown file and confirm the ingest counts appear.
2. Run a search and confirm results appear.
3. Ask one question and confirm the answer with sources or abstention.
4. Stop the backend and repeat step 3. **Expected**: a clear alert in the app, and the app keeps running (C-24).

Gate for slice 5: `services/backend_client.py` unit tests with mocked HTTP pass; the four manual steps above behave as described.

## 9. Security checks (all slices)

- `grep -R "OPENROUTER_API_KEY\|sk-or-" spring-backend/ --exclude-dir=target` returns no key values.
- Backend log contains no document text: search the log for a distinctive sentence from the ingested file; expect no match (FR-034).
- The runner's child environment does not include `OPENROUTER_API_KEY` (unit test on the environment allowlist; FR-030).

## 10. Evaluation (SC-004 to SC-007, live, opt-in)

Run the golden sets only with a key and the stack running. Record results in `spring-backend/target/rag-eval/report.json`. Targets come from the spec's success criteria; any shortfall is recorded with the reason, not silently accepted.
