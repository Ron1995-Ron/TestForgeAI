# spring-backend

The RAG and agent backend for TestForge AI. It ingests project documents into a Chroma knowledge base, answers
questions with citations, and runs an agent that inspects a page in headless Chromium, writes Playwright tests, and
runs them. The Streamlit app calls it over HTTP at `http://127.0.0.1:8090` (FR-033, C-37).

> **Demo use only (D-4, C-35).** Generated test code runs with the operator's OS privileges and unrestricted network
> and file access. Shared deployment is not permitted without a container sandbox. The backend logs this notice at
> startup.

## Requirements

| Item | Version or note |
|------|-----------------|
| Java | 21 (`java -version`) |
| Maven | 3.9 or later (`mvn -v`) |
| Docker | For the Chroma vector store and for the Testcontainers tests |
| Chromium | Playwright 1.47.0 expects chromium-1134. Install with the Playwright CLI on first run |
| OpenRouter key | `OPENROUTER_API_KEY`, set in the environment or in the repository's uncommitted `.env` |

The key is read at startup and is never logged, returned in an error response, or passed to a child process (C-30).

## Chat model and embeddings

- The chat model is fixed to `anthropic/claude-haiku-5.5` in one configuration property (C-29). There is no override.
- Embeddings use `openai/text-embedding-3-small` through OpenRouter (C-31). Vectors are 1536 floats.

## Run the vector store

From the repository root:

```bash
docker run -d --name testforge-chroma -p 8000:8000 -v testforge-chroma-data:/data chromadb/chroma:1.5.10.dev326
curl -s http://localhost:8000/api/v2/heartbeat
```

The tag matches `chroma.image` in `pom.xml`.

### Chroma storage (keep the volume)

The image writes its vectors to `/data` (`persist_path` in the image's `/config.yaml`). The `-v testforge-chroma-data:/data`
option keeps them in a named Docker volume, so they survive `docker rm` and container recreation.

Without the volume, the vectors live only inside the container. If that container is removed, the vectors are gone,
but `spring-backend/data/ledger.json` still lists the pieces. Ingest then treats those pieces as unchanged and does not
write them again, so searches return nothing and nothing is reported as an error.

To guard against this, the backend compares the ledger's piece total with the Chroma collection's count at startup
(`KnowledgeBaseReconciler`). If Chroma holds fewer pieces than the ledger records, it logs a WARN such as:

```text
knowledge base mismatch: ledger lists 8 pieces but Chroma collection testforge-knowledge holds 0; 8 are missing ...
```

If you see that warning, either restore the Chroma volume, or move `data/ledger.json` aside and re-ingest the
sources. Do not delete the ledger without first moving it aside.

To recreate a container that already exists without a volume, remove it and start it again with the command above.
Re-ingest the sources afterwards.

## Run the backend

```bash
cd spring-backend
mvn -B spring-boot:run
```

The service listens on `127.0.0.1:8090` only (`application.yml`, `server.address`). A connection from another
interface fails.

## Offline tests (no key, no network, C-38)

```bash
cd spring-backend
mvn -B test
```

These are the unit and slice tests. They use fake chat, embedding, and browser components, and they never open a
socket to OpenRouter. Live checks are skipped unless `TESTFORGE_LIVE=1` is set. Both gates are in
`src/test/java/com/testforge/backend/it/`.

Run this after any change, before the live checks.

## Live checks (opt-in, need Docker, Chromium, and a key)

Set `TESTFORGE_LIVE=1` and make sure `OPENROUTER_API_KEY` is in the environment or `.env`. Then run one class at a
time:

```bash
cd spring-backend
TESTFORGE_LIVE=1 mvn -B test -Dtest=InspectDomLiveIT              # B-048: DOM inspection of a loopback page
TESTFORGE_LIVE=1 mvn -B test -Dtest=AgentTestGenerationLiveIT     # B-049: ten pages, generate and run (SC-007)
TESTFORGE_LIVE=1 mvn -B test -Dtest=GroundedAnswerLiveIT          # grounded answers (SC-005, SC-006)
TESTFORGE_LIVE=1 mvn -B test -Dtest=RetrievalGoldenLiveIT         # golden retrieval (SC-004)
TESTFORGE_LIVE=1 mvn -B test -Dtest=EmbeddingProbeLiveIT          # embedding size probe (S4)
```

The `AgentTestGenerationLiveIT` run writes its evidence under `target/live-evidence/`. Those files are not committed.
The Testcontainers-based classes start their own Chroma container, so they need Docker and no manual setup.

## HTTP API

The contract is `specs/001-spring-rag-agent/contracts/backend-api.yaml`. The endpoints are:

- `POST /api/ingest`: one file, `docType` optional. Markdown, plain text, or PDF, up to 10 MB.
- `GET /api/search?q=&k=`: `k` is 1 to 20.
- `POST /api/chat`: `mode` is `ANSWER` or `TEST_GENERATION`. Test generation needs `targetUrl`, `featureName`,
  `framework`, and `javaPackage`.

Errors use one fixed `ErrorResponse` code per case. Generated tests may only target hosts on the allowlist
(`localhost` and `127.0.0.1` by default), and every run goes through the backend's test runner under the C-27
controls.

## Security notes

- Bind is loopback only (C-37). Do not change `server.address` for a shared machine.
- `.env` is listed in the repository's `.gitignore`. Do not commit it.
- `spring-backend/src` and its resources contain no key-shaped value. `SecretsScanTest` checks this on every offline
  run (B-066).
- Logs record source names, counts, and error types. They never record document text, questions, embedding values, or
  the key (`LogRedactionTest`, B-064).

## Specifications

- `specs/001-spring-rag-agent/` holds the spec, plan, tasks, quickstart, contracts, and evidence for this backend.
- `.specify/memory/constitution.md` holds backend principles I to V. Section 8 of `specs/constitution.md` governs
  where the two conflict (C-39).
