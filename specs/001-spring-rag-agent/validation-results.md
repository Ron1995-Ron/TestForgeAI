# Validation results: spring-backend and Streamlit integration

**Run date**: 2026-12-11. **Tasks**: B-067 (offline gate), B-068 (quickstart §4 to §8 end to end).
**Raw outputs**: `evidence/phase8/` (responses, reports, sample generators, and the backend startup excerpt).

**Environment**: Java 21, Maven 3.9 (offline, `-o`), Python 3.14.4 (`.venv`), Chroma `chromadb/chroma:1.5.10.dev326`
on `localhost:8000`, backend `spring-backend-0.1.0-SNAPSHOT.jar` built from this tree on `127.0.0.1:8090`, chat model
`anthropic/claude-haiku-5.5` and embedding model `openai/text-embedding-3-small` through OpenRouter. The §7 target was a
loopback static server for `golden/pages/login.html` on `127.0.0.1:8092` (see deviation 3).

## 1. Offline gate (B-067, SC-011, C-38)

Both suites were run with `OPENROUTER_API_KEY` unset, inside a network namespace (`unshare -rn`), so no socket to a
network was possible.

| Suite | Command | Result |
|-------|---------|--------|
| spring-backend | `mvn -B -o -Dmaven.repo.local=$HOME/.m2/repository test` | 151 tests, 0 failures, 0 errors, 0 skipped. BUILD SUCCESS |
| Python app | `.venv/bin/python -m unittest discover -s tests` | 243 tests, OK |

The 151 Java tests include the three new Phase 8 classes: `LogRedactionTest` (2), `BindAddressTest` (2), and
`SecretsScanTest` (3). The Python count includes `test_backend_client.py` (16), `test_app_boundary.py` (5), and
`test_app_backend_panel.py` (8).

## 2. Live end-to-end (B-068)

All requests went to the live backend. Times are wall-clock values from `curl -w %{time_total}` or the AppTest runner.

### §3 Start the backend

| Check | Result |
|-------|--------|
| Ready | Spring Boot started in 7.7 s. First successful `GET /api/search` on the second poll |
| Startup log | Shows the D-4 demo-use notice (WARN), `Embedding provider=openrouter model=openai/text-embedding-3-small dimensions=1536`, and `Vector store: Chroma collection=testforge-knowledge` |
| Key in log | 0 key-shaped values |
| Loopback only | `ss` shows `[::ffff:127.0.0.1]:8090`. A connection to the machine's non-loopback address failed (FR-033) |

### §4 Slice 1: ingest (FR-001 to FR-012, SC-001 to SC-003)

Sample pack built by `evidence/phase8/make_samples.py` and `make_dense.py` in a scratch directory outside the repo.

| Step | Request | HTTP | Time | Result | Expected | Pass |
|------|---------|------|------|--------|----------|------|
| 4.1 | `login-acceptance.md`, `ACCEPTANCE_CRITERIA` | 200 | 1.58 s | added 1, unchanged 0, removed 0 | added > 0 | yes |
| 4.2 | same file again | 200 | 0.19 s | added 0, unchanged 1, removed 0 | unchanged = first pieceCount (1) | yes (SC-002) |
| 4.3 | one paragraph edited (30 to 45 minutes) | 200 | 0.85 s | added 1, unchanged 0, removed 1 | small added and removed | yes (SC-003 checked in §5) |
| 4.4 | `notes.docx` | 400 | 0.01 s | `UNSUPPORTED_FILE` | 400 UNSUPPORTED_FILE | yes |
| 4.5 | `empty.txt` | 400 | 0.01 s | `EMPTY_DOCUMENT` | 400 EMPTY_DOCUMENT | yes |
| 4.6 | 11 MB `.txt` | 413 | 0.16 s | `FILE_TOO_LARGE` | 413 FILE_TOO_LARGE | yes |
| 4.7 | image-only PDF | 400 | 0.19 s | `NO_EXTRACTABLE_TEXT` | 400 NO_EXTRACTABLE_TEXT | yes |
| 4.8 | `login-api.txt`, `API_DOCUMENTATION` | 200 | 0.87 s | added 1 | added > 0 | yes |
| 4.9 | `login-spec.pdf` (text PDF, 2 pages) | 200 | 1.10 s | added 1 | added > 0 | yes |
| 4.10 | `spec-20-pages.pdf` (20 pages, sparse, about 1 KB per page) | 200 | 1.12 s | 8 pieces | ingest under 2 min (SC-001) | yes |
| 4.11 | `spec-20-pages-dense.pdf` (20 pages, about 8 KB per page, 169 KB) | 200 | **4.39 s** | 57 pieces | ingest under 2 min (SC-001) | yes |

The ledger (`spring-backend/data/ledger.json`) lists every source with its SHA-256, byte size, and piece IDs (§4 gate).
Spike S3 and S4 are covered by `OverlapPrefixSplitterTest` and the live `EmbeddingProbeLiveIT` (section 2.6).

### §5 Slice 2: retrieve (FR-013 to FR-015, SC-004)

| Request | HTTP | Time | Result | Expected | Pass |
|---------|------|------|--------|----------|------|
| `k=0` | 400 | 0.01 s | `INVALID_REQUEST`, "k must be between 1 and 20." | 400 INVALID_REQUEST | yes |
| `k=21` | 400 | 0.00 s | `INVALID_REQUEST` | 400 INVALID_REQUEST | yes |
| `q=account lockout after failed logins&k=3` | 200 | 0.64 s | 3 hits, scores 0.533, 0.469, 0.451, highest first | up to 3, highest first | yes |
| `q=quantum chromodynamics lattice gauge fields&k=3` | 200 | 0.62 s | **3 hits, scores 0.207 to 0.211** | `results: []` | **no (deviation 1)** |

Golden retrieval (live, opt-in, `RetrievalGoldenLiveIT`): **30 of 30 questions hit at top 5** with floor 0.20, target 0.90
(SC-004). The test took 28.7 s.

### §6 Slice 3: grounded answers (FR-016 to FR-020, SC-005, SC-006)

| Request | HTTP | Time | Result | Expected | Pass |
|---------|------|------|--------|----------|------|
| "How many failed logins lock the account?" | 200 | 4.50 s | `abstained: false`. Answer reports the conflict between the two sources (30 vs 45 minutes). Sources: `login-spec.pdf`, `login-acceptance.md`, `login-api.txt` | answer from ingested text; sources list `login-acceptance.md` | yes (see deviation 2) |
| "What is the refund policy for annual plans?" | 200 | 0.68 s | `abstained: true`, `sources: []`, "The knowledge base does not contain this information." | abstain, no sources | yes |
| Follow-up with history ("And after how many minutes does it unlock?") | 200 | 3.84 s | Answer reflects the prior turn and reports the same conflict | reflects prior turn | yes |

Golden abstention (live, opt-in, `GroundedAnswerLiveIT`): **20 of 20 unanswerable questions abstained** (target 0.95),
with **0 answers that lacked sources** (`groundedWithoutSources`). The test took 54.1 s. This test covers the
unanswerable set only. Answerable golden accuracy is not measured by this class.

### §7 Slice 4: agentic test generation (FR-021 to FR-030, SC-007, SC-008)

| Request | HTTP | Time | Result | Expected | Pass |
|---------|------|------|--------|----------|------|
| Quickstart message verbatim, `targetUrl` `http://127.0.0.1:8092/login.html`, JUNIT5, `login`, `com.testforge.automation` | 200 | 31.2 s | `inspectDom` OK, `runGeneratedTest` OK. Classes `LoginPage` and `LoginTest`. One `package` line in each file. No `Thread.sleep`. `testRun.outcome = FAILED` ("1 of 1 tests failed or errored") | 200, inspectDom OK, two classes, one package line each, no Thread.sleep, outcome one of the defined values | yes (see deviation 4) |
| `targetUrl` `https://example.com/` | **403** | 0.01 s | `HOST_NOT_ALLOWED`, `allowedHosts: ["localhost","127.0.0.1"]` | 403 HOST_NOT_ALLOWED with allowedHosts | yes |
| Backend log contains `example.com` | — | — | 0 lines | no outbound request | yes (FR-022, SC-008) |
| Validation (two `package` lines) | — | — | Not reproducible over curl. Covered offline by `AgentServiceTest` (RUNBAD) and `GeneratedTestValidatorTest` | 422 VALIDATION_FAILED | covered offline (deviation 6) |

Opt-in live `AgentTestGenerationLiveIT` (SC-007, 10 pages) was not rerun in this pass. Its last green run is at
commit `7112d02`: 10 of 10 PASSED. See deviation 9.

### §8 Slice 5: Streamlit integration (FR-036, SC-010)

Run by `evidence/phase8/s8-streamlit.txt`: AppTest drives the real `app.py` button handlers against the live backend.

| Step | Result | Time | Pass |
|------|--------|------|------|
| Ingest `cart-spec.md` (same file-like path as the uploader) | piece count 1, added 1 | 0.76 s | yes |
| Search "guest cart how many days" | 3 hits, top `cart-spec.md` at 0.308 | 0.66 s | yes |
| Ask "How long do items stay in a guest cart?" | "Items stay in a guest cart for seven days." with one citation table, no exception | 2.16 s | yes |
| Ask an unanswerable question | Abstention text in an info box, no exception | 2.06 s | yes |
| Backend stopped, ask again | `st.error`: "The backend is not running or cannot be reached at 127.0.0.1:8090. Start it and try again." No exception, other tabs render | 0.05 s | yes (C-24) |
| Scripted sequence total | | **8.61 s** | proxy for SC-010 (deviation 8) |

## 3. Deviations and findings

1. **No-match search returned hits (open decision).** The quickstart expects `results: []` for an unrelated query. The
   floor is 0.20, and the three hits score 0.207 to 0.211, just above it. The floor was set in Slice 2 and is unchanged
   here. Raising it, for example to 0.25, would need a golden retrieval re-run (SC-004 target 0.90). Decide before
   changing it.
2. **Conflicting sample data.** The §4 edit set the acceptance criteria to 45 minutes, and `login-spec.pdf` says 30.
   The grounded answer reported the conflict instead of picking one value, which is the intended behaviour. It is not a
   failure of §6.
3. **Port 8092, not 8080.** The quickstart names `127.0.0.1:8080`, but another process holds 8080 on this machine. The
   fixture was served on 8092 instead. The allowlist matches the host, so the port does not affect the check.
4. **§7 FAILED is the expected outcome for this prompt.** The prompt asks for a dashboard heading, and the login fixture
   has none. Phase 6 saw the same result. The quickstart only requires one of the defined outcomes.
5. **Invented test credentials.** For the §7 request, the model wrote `qa.user@example.com` / `ValidPass123` as constants,
   because the request gave no credentials. These are test data and not navigation. The backend log has no `example.com`
   line. The finding is about prompt quality. A follow-up could tell the model to use only credentials the request gives.
6. **422 path not reproduced over curl.** The model chooses the sources, so a two-`package` file cannot be requested
   directly. The rule is covered offline by `AgentServiceTest` (RUNBAD) and `GeneratedTestValidatorTest`, both in the
   151 passing tests.
7. **§4 single-piece samples.** Each small sample is one piece, so "unchanged covers the rest" in step 4.3 holds only
   trivially. The dense 20-page PDF (57 pieces) gives the realistic measure.
8. **§8 is AppTest, not a browser, and SC-010 is a proxy.** AppTest cannot drive the file uploader, so the ingest used
   the same `backend_client` path that `app.py` calls with the uploaded file. No browser click-through was done, and
   Python Playwright is not a dependency. The 8.6 s is a scripted sequence, not a timing of a first-time user.
9. **Two live classes not rerun (closed).** `AgentTestGenerationLiveIT` and `InspectDomLiveIT` were not rerun in this
   pass. Both are now rerun on 2026-12-11 with a live key, and both pass. See §5.

## 4. Cleanup

- Backend (PID of the started jar), the page server, and the `testforge-chroma` container were stopped and removed.
  Ports 8000, 8090, and 8092 are free.
- The dev ledger from earlier work was moved to `spring-backend/target/phase8-prior-ledger.json` before the run, so §4
  starts from an empty knowledge base. Nothing was deleted.
- Testcontainers containers from the opt-in classes were removed by their own lifecycle.

## 5. Live reruns and runner timing (2026-12-11, closes deviation 9 and T009)

Run with `TESTFORGE_LIVE=1` and `OPENROUTER_API_KEY` from `.env`, one class at a time, from `spring-backend/`. The
long-running `chroma` container from §2 (`spring-backend-chroma-1`, port 8000) was running during the runs and was not
stopped.

| Class | Command | Result | Evidence |
|-------|---------|--------|----------|
| `InspectDomLiveIT` (B-048) | `TESTFORGE_LIVE=1 mvn -B test -Dtest=InspectDomLiveIT` | 1 run, 0 failures, 0 errors, 0 skipped. BUILD SUCCESS. Wall 12 s (Maven, including Spring context start) | `target/live-evidence/inspect-dom-login.txt`: loopback URL, `allowedBy: LOOPBACK`, `blockedRequests: 0`, three labelled controls |
| `AgentTestGenerationLiveIT` (B-049, SC-007) | `TESTFORGE_LIVE=1 mvn -B test -Dtest=AgentTestGenerationLiveIT` | 1 run, 0 failures, 0 errors, 0 skipped. BUILD SUCCESS. Test body 242.9 s | `target/live-evidence/agent-test-generation.json` |

**SC-007 (AgentTestGenerationLiveIT)**: 10 of 10 pages ran to completion with outcome PASSED (rate 1.0, target 0.80).
All 10 responses were HTTP 200 with no error code. Five pages were JUnit 5 and five were TestNG. Every page had only
`OK` tool outcomes (two or three per page), 1 or 2 test cases, a present source pair, `testforge.baseUrl` read, and no
literal address. Per-page durations were 18.8 s to 33.3 s.

**Runner startup timing (T009, `services/test_runner.run_generated_suite`)**: the generated `Login` JUnit 5 suite from
the §4 run was run against `golden/pages/login.html`, served on `127.0.0.1:8765`. The script is kept outside the repo
in `/tmp/coldrun/time_run.py`.

| Run | Maven local repository | Status | Wall clock | First output line | Tests |
|-----|------------------------|--------|------------|-------------------|-------|
| Cold | Empty `/tmp/coldrun/m2-cold`, set with `MAVEN_OPTS` | PASSED | 22.3 s | 2.3 s | 1 of 1 PASS |
| Warm | Same repository, now populated | PASSED | 8.3 s | 2.0 s | 1 of 1 PASS |

- The cold run used an empty repository in `/tmp` through `MAVEN_OPTS`. `~/.m2` was not cleared. The cold run
  populated 52 jars (177 MB). `~/.m2` still holds 786 jars.
- Both runs are well inside the 120-second limit (`RUN_TIMEOUT_SECONDS`), so the limit stays as approved.
- The cold run's Maven download time is included in the 22.3 s.
- The fixture was a copy of `golden/pages/login.html` on port 8765. Earlier runs used port 8092. The port does not affect
  the timing.
