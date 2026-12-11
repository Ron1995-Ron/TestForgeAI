# Data Model: Spring RAG and Agentic Test Generation Backend

**Feature**: 001-spring-rag-agent | **Date**: 2026-12-11 | **Plan**: [plan.md](./plan.md)

This model covers what the backend stores, what it returns, and what it holds in memory for one request.
The vector store holds piece text and embeddings. The ledger holds bookkeeping only (IDs, hashes, labels).
No document text is written outside Chroma.

---

## Entities

### SourceDocument (ledger record, one per normalized source name)

| Field | Type | Rules |
|-------|------|-------|
| `sourceKey` | string | Source name lower-cased and trimmed. Unique in the ledger. Max 200 characters. |
| `displayName` | string | Original name as supplied (or file name). For display only. |
| `docType` | enum | `QA_SPECIFICATION`, `ACCEPTANCE_CRITERIA`, `API_DOCUMENTATION`, `PAGE_OBJECT_REFERENCE`, `OTHER`. Default `OTHER` (FR-002). |
| `fileType` | enum | `MARKDOWN`, `TEXT`, `PDF`. Derived from the extension (FR-001). |
| `contentSha256` | hex string (64) | SHA-256 of the normalized extracted text. |
| `byteSize` | integer | Upload size. At most 10 485 760 (FR-010). |
| `pieceIds` | list of UUID strings | IDs of the pieces this source currently owns. Sorted. |
| `ingestedAt` | ISO-8601 UTC | Time of the last successful ingest of this source. |

**Validation**: a source with no extractable text is never recorded (FR-011). A failed ingest leaves the record unchanged (FR-009).

### Piece (vector-store record, one per chunk)

| Field | Type | Rules |
|-------|------|-------|
| `id` | UUID string | Derived per the identity rule below. Primary key in Chroma. |
| `text` | string | Base segment (up to 500 tokens) plus overlap prefix (up to 100 tokens). Up to 600 tokens total. Subject to decision D-2 for short pieces. |
| `metadata.source` | string | `sourceKey` (used for filtering and citations). |
| `metadata.title` | string | `displayName`. |
| `metadata.docType` | string | Enum value. |
| `metadata.position` | integer | Zero-based ordinal within the source. Part of the identity. |
| `metadata.tokenCount` | integer | Tokens in `text`. |
| `metadata.contentSha256` | hex string | Hash of the source content that produced this piece. |
| `embedding` | float vector | Length equals the knowledge base's recorded dimension (1536 for the primary model). |

**Relationship**: each Piece belongs to exactly one SourceDocument (`metadata.source` equals `sourceKey`).

### PieceIdentity (rule, not stored)

```text
normalizedKey = lowercase(trim(sourceKey))
digest        = SHA-256( utf8(normalizedKey) || 0x1F || utf8(position) || 0x1F || utf8(text) )
id            = first 16 bytes of digest, version nibble set to 8, variant bits set to RFC 9562
```

Identical source, position, and text always yield the same ID (FR-005). Changing any of the three yields a different ID.

### KnowledgeBaseState (ledger header, one per data directory)

| Field | Type | Rules |
|-------|------|-------|
| `embeddingProvider` | enum | `openrouter` or `onnx`. Recorded at first ingest. |
| `embeddingModel` | string | Slug, for example `openai/text-embedding-3-small`. |
| `vectorDimension` | integer | 1536 for the primary model, 384 for the fallback. |
| `chunkSizeTokens` | integer | 500 at first ingest (recorded so a later change is detected). |
| `chunkOverlapTokens` | integer | 100 at first ingest. |
| `schemaVersion` | integer | 1. |

**Rule (FR-012)**: on startup and before any ingest or search, the configured embedding model and dimension must equal the recorded values. A mismatch returns `KB_MODEL_MISMATCH` and does not touch the store. Rebuilding requires deleting the ledger and the Chroma collection, which is an explicit operator action in v1.

### SearchResult (response only)

| Field | Type | Rules |
|-------|------|-------|
| `pieceId` | UUID string | From Piece.id. |
| `source` | string | Source key. |
| `title` | string | Display name. |
| `position` | integer | From metadata. |
| `text` | string | Piece text. |
| `score` | number in [0, 1] | Cosine similarity, `1 - distance` (research R-04, verify spike S1). |

Ordered by `score` descending. At most `k` results, where `k` is 1 to 20 (FR-013, FR-014).

### ChatTurn (request and response)

| Field | Type | Rules |
|-------|------|-------|
| `message` | string | Required. 1 to 8000 characters. |
| `history` | list of `{role, content}` | Optional. Roles `user` or `assistant` only. Max 20 turns. Not persisted (FR-019). |
| `mode` | enum | `ANSWER` (default) or `TEST_GENERATION`. |
| `answer` | string | Model text. Empty only when an error is returned. |
| `abstained` | boolean | `true` when no piece reached the `similarity-floor` (no model call), or when the model reply has `answerable=false`, equals the abstain sentence (trimmed, case-insensitive), or cannot be parsed (fail closed). See plan.md "Abstention and relevance" (FR-017). |
| `sources` | list of Citation | The pieces the model was grounded on (score at or above `best - answer-margin`, floor-passing), deduplicated. Empty when `abstained` (FR-018). |

### Citation

| Field | Type | Rules |
|-------|------|-------|
| `source` | string | Source key. |
| `title` | string | Display name. |
| `position` | integer | Piece position. |
| `pieceId` | UUID string | For debugging. |

Deduplicated by `(source, position)` (spec: "deduplicated `{source, title, section}`" pattern, applied to position).

### PageInspection (tool result)

| Field | Type | Rules |
|-------|------|-------|
| `url` | string | As requested, after normalization. |
| `host` | string | Host part, lower-cased. Must pass `AllowlistGuard` before any request (FR-022). |
| `allowedBy` | enum | `LOOPBACK` or `CONFIGURED`. |
| `summary` | string | Interactive elements with role, accessible name, label, and test ID. At most 32 768 bytes (FR-023). |
| `truncated` | boolean | `true` when `summary` was cut. The output states the truncation. |
| `blockedRequests` | integer | Subresource or redirect requests aborted by the route guard. |

**Refusal shape**: a request to a non-allowlisted host returns `HOST_NOT_ALLOWED` with the list of allowed hosts (acceptance scenario 3 of User Story 4). No request is sent.

### GeneratedTestSet (request to the tool, response from the agent)

| Field | Type | Rules |
|-------|------|-------|
| `featureName` | string | PascalCase after conversion. Used for class names `<Feature>Page`, `<Feature>Test` (C-14). |
| `framework` | enum | `JUNIT5` or `TESTNG` (C-15). |
| `javaPackage` | string | Valid Java package name. Default `com.testforge.automation`. |
| `pageSource` | string | Exactly one `package` line equal to `javaPackage`. Declares `<Feature>Page`. No `Thread.sleep`. |
| `testSource` | string | Exactly one `package` line equal to `javaPackage`. Declares `<Feature>Test`. Uses only the selected framework. No `Thread.sleep`. |

**Validation**: `GeneratedTestValidator` runs before any workspace exists. Failure returns `VALIDATION_FAILED` with the rule that failed (FR-024, FR-025).

### TestRun (tool result)

| Field | Type | Rules |
|-------|------|-------|
| `outcome` | enum | `PASSED`, `FAILED`, `ERROR`, `TIMED_OUT`, `TOOLCHAIN_MISSING` (FR-028). |
| `tests` | list of `{className, name, status, message}` | From Surefire XML. `status` is `PASS`, `FAIL`, `ERROR`, or `SKIPPED`. Messages capped at 2000 characters each. |
| `output` | string | Console log, capped at 200 000 characters, with a truncation notice when cut. |
| `durationMs` | integer | Wall time. At most 120 000 plus the kill wait. |
| `workspaceRemoved` | boolean | `true` after cleanup (FR-026). |

### ToolBudget (per request, in memory)

| Field | Type | Rules |
|-------|------|-------|
| `remaining` | integer | Starts at `testforge.agent.max-tool-calls` (default 10). Each tool call decrements it. At 0 a tool returns a budget-exhausted result and does not execute (FR-029). |
| `calls` | list of `{tool, argumentsSummary, outcome}` | Returned with the chat response for transparency. Arguments summarized, never secrets. |

### AllowedHost (configuration)

| Field | Type | Rules |
|-------|------|-------|
| `host` | string | `localhost` and `127.0.0.1` always present. Others from `testforge.allowlist.hosts`. Case-insensitive. |
| `origin` | enum | `LOOPBACK` or `CONFIGURED`. |

---

## Ledger file (`./data/ledger.json`)

Written atomically (temp file, then move). Single writer (ingestion is serialized by one lock).

```json
{
  "schemaVersion": 1,
  "knowledgeBase": {
    "embeddingProvider": "openrouter",
    "embeddingModel": "openai/text-embedding-3-small",
    "vectorDimension": 1536,
    "chunkSizeTokens": 500,
    "chunkOverlapTokens": 100
  },
  "sources": {
    "acceptance-criteria-login": {
      "displayName": "Acceptance-Criteria-Login.md",
      "docType": "ACCEPTANCE_CRITERIA",
      "fileType": "MARKDOWN",
      "contentSha256": "9f2c...",
      "byteSize": 18342,
      "pieceIds": ["3c1e8f0a-....-8...", "a77b02d4-....-8..."],
      "ingestedAt": "2026-12-11T10:15:02Z"
    }
  }
}
```

Contains no document text, no embeddings, and no key (C-30, FR-034).

---

## State transitions

**Source lifecycle** (no delete endpoint in v1):

```text
absent --ingest (new key)--------------> ingested
ingested --ingest (same key, same hash)-> ingested   (added=0, removed=0, unchanged=N)
ingested --ingest (same key, new hash)-> ingested   (added=new-only, removed=stale-only)
any --ingest fails at embed-------------> unchanged  (nothing written, FR-009)
any --ingest fails at delete-----------> ledger still old; next ingest reconciles (R-07)
```

**Knowledge base lifecycle**:

```text
empty --first successful ingest--> recorded (KnowledgeBaseState written)
recorded --config matches--------> usable
recorded --config differs--------> refused (KB_MODEL_MISMATCH) until rebuilt
```

**Agent request lifecycle**:

```text
received -> validated -> (inspectDom | runGeneratedTest | answer)* -> completed
                                 |                     ^
                                 +-- budget 0 ---------+  stops with partial output (FR-029)
```

---

## Ingestion response (per document)

| Field | Meaning |
|-------|---------|
| `source` | Source key. |
| `docType` | Stored label. |
| `pieceCount` | Pieces owned after the ingest. |
| `added` | Pieces newly upserted. |
| `unchanged` | Pieces already present and kept. |
| `removed` | Stale pieces deleted. |
| `embeddingModel` | Recorded model, for verification. |
