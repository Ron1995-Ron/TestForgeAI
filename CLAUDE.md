# CLAUDE.md — TestForge AI

## Project Overview

TestForge AI is a Python + Streamlit QA assistant. The user pastes a user story or feature requirement and the app generates:

1. **Manual test cases** — Positive, Negative, Edge, and Boundary cases, rendered in a table and exportable as CSV and Excel.
2. **Java Playwright Page Object Model (POM) automation scripts** — a Page class plus a JUnit 5 or TestNG Test class. Each class is exportable as its own `.java` file, and both are also available together as a single `.zip` bundle.

`spring-backend/` is the primary RAG and agentic backend (Java 21, Spring Boot, Spring AI). It owns document ingestion and vector retrieval, grounded answers via `QuestionAnswerAdvisor`, and the QA agent tools for Playwright DOM inspection and test execution. The Streamlit app calls it over HTTP. See section 8 of `specs/constitution.md` and `.specify/memory/constitution.md`.

## Tech Stack

| Layer      | Technology                                                                 |
|------------|----------------------------------------------------------------------------|
| Language   | Python 3.14 (verified locally: `Python 3.14.4`) for the Streamlit app; Java 21 for `spring-backend/` |
| Frontend   | Streamlit (`app.py`) — sidebar controls for OpenRouter model selection, JUnit 5 / TestNG framework toggle, and download buttons |
| Backend    | `spring-backend/`: Java 21, Spring Boot, Spring AI, Maven. Primary RAG and agentic backend (C-28) |
| LLM API    | OpenRouter. Streamlit app: `openai` Python SDK. `spring-backend/`: Spring AI OpenAI-compatible client, chat model fixed to `anthropic/claude-haiku-5.5` (C-29) |
| Config     | Streamlit app: `python-dotenv` loads `OPENROUTER_API_KEY` from `.env`. `spring-backend/` reads the same variable from the environment or `.env` (C-30) |
| Exports    | `pandas` + `openpyxl` for CSV and Excel                                    |

Python dependencies are listed in `requirements.txt`: `streamlit`, `openai`, `python-dotenv`, `pandas`, `openpyxl`. Backend dependencies are declared in `spring-backend/pom.xml`.

## Folder Structure

```
TestForgeAI/
├── app.py                  # Streamlit entry point: UI, sidebar, download buttons
├── services/
│   ├── llm_client.py       # OpenRouter client wrapper (openai SDK)
│   ├── test_runner.py      # Runs generated Java via Maven, with timeout and results (Revision 7, T007)
│   └── backend_client.py   # HTTP client for spring-backend: ingest, search, chat; stdlib urllib, never reads the key (B-061, FR-036)
├── java_runner/
│   └── pom.xml             # Maven template for the test runner (Playwright 1.47.0; JUnit 5 / TestNG profiles)
├── spring-backend/         # Primary RAG and agentic backend: Java 21, Spring Boot, Spring AI (C-28 to C-39)
│   ├── README.md           # Run, test, and live-check commands; HTTP API; demo-use notice (D-4, C-35)
│   ├── pom.xml             # Maven build; Spring Boot and Spring AI versions pinned (C-29)
│   └── src/                # Gateway config, ingestion, retrieval, grounded answers, @Tool methods
├── prompts/
│   └── test_prompts.py     # Prompt templates for manual tests and Java POM generation
├── utils/
│   └── exporter.py         # CSV / Excel / .java file export helpers
├── tests/                  # unittest suite (added in T006)
├── specs/                  # Spec Kit documents — source of truth
│   ├── constitution.md     # Ground rules (C-01..C-39); read first
│   ├── spec.md             # Feature specification (the "what" and "why")
│   ├── plan.md             # Architecture, contracts, JSON schemas (the "how")
│   └── tasks.md            # Ordered implementation checklist T001..T009
├── .specify/memory/
│   └── constitution.md     # Spec Kit constitution: principles I–V for spring-backend/
├── run.sh                  # Launcher: checks .venv, starts the app on 127.0.0.1:8501
├── requirements.txt
├── .env.example            # Template: OPENROUTER_API_KEY=your_key_here
├── .env                    # Local secrets — never committed
├── .gitignore
└── CLAUDE.md
```

Responsibilities:
- `app.py` contains UI code only. It calls into `services/`, `prompts/`, and `utils/` and does not build prompts or call the API directly.
- `services/llm_client.py` is the only Streamlit-app module that creates the OpenAI client or calls OpenRouter. Spring AI chat-client construction is confined to the gateway configuration class in `spring-backend/` (C-08, C-29).
- `services/test_runner.py` is the only Python module that compiles or runs generated Java, under constitution rule C-27 (temporary workspace, no API key in the child environment, 120-second timeout). The test-execution tool in `spring-backend/` is the only Java runner in that module's place and follows the same controls (C-35).
- `spring-backend/` owns the RAG and agentic functions: ingestion with deterministic chunk IDs, retrieval, grounded answers via `QuestionAnswerAdvisor`, and the `@Tool` methods for DOM inspection and test execution (C-28 to C-36). The Streamlit app reaches it over HTTP through a client module in `services/`; the module name is set in `specs/plan.md`.
- `prompts/test_prompts.py` holds prompt strings and builders only, with no I/O.
- `utils/exporter.py` converts generated data to CSV, Excel, and `.java` file bytes or strings. It also builds the `.zip` bundle that contains the Page class and Test class, using the standard-library `zipfile` module (no extra dependency).

## OpenRouter Setup Rules

- Streamlit app: use the `openai` SDK with `base_url="https://openrouter.ai/api/v1"`. `spring-backend/`: use Spring AI's OpenAI-compatible chat client with the same base URL (C-29).
- Streamlit app: read the key from the environment after calling `load_dotenv()` from `python-dotenv`: `os.getenv("OPENROUTER_API_KEY")`. `spring-backend/` reads the same variable from the environment or `.env` at startup (C-30).
- Never hardcode API keys or commit `.env`. `.env` is listed in `.gitignore`. `.env.example` is the only committed env file. Keys MUST NOT appear in logs, HTTP error responses, or child-process environments.
- Streamlit app: if the key is missing, show a clear error in the Streamlit UI instead of crashing.
- Streamlit app: model IDs use OpenRouter's `provider/model` slug format. The model list comes from the sidebar selector. Do not hardcode a single model in multiple places.
- `spring-backend/` is the exception to the sidebar rule. Its chat model MUST be exactly `anthropic/claude-haiku-5.5`, defined in one configuration property, with no fallback or override (C-29).
- Keep all Streamlit-app OpenRouter calls inside `services/llm_client.py`. Keep all Spring AI chat-client construction inside the gateway configuration class in `spring-backend/` (C-08, C-29).

## Spec-Driven Development

This project is built with GitHub Spec Kit. The documents in `specs/` are the source of truth.

- **Before writing or changing any code, read [specs/constitution.md](specs/constitution.md).** Its rules (C-01 to C-39) are non-negotiable. Cite rule IDs when a change touches them.
- For `spring-backend/`, also read [.specify/memory/constitution.md](.specify/memory/constitution.md) (principles I to V). Section 8 of `specs/constitution.md` mirrors it, and section 8 governs wherever the two stacks conflict for backend code (C-39).
- Feature requirements live in `specs/spec.md` (FR-*, AC-*). Technical contracts and JSON schemas live in `specs/plan.md`.
- Implementation proceeds through [specs/tasks.md](specs/tasks.md) in order (T001 → T006). Each change maps to a task ID, and each task is checked off only after its verification items pass.
- Backend work proceeds in vertical slices in this order: ingest, retrieve, answer, tool (C-38).
- No Python or Java application source file is created for a feature until the four spec documents are approved.
- If implementation must diverge from a spec, update the spec first.

## Working Conventions

- Run locally with `streamlit run app.py`. Use a virtual environment in `.venv/` (git-ignored).
- Backend slice tests MUST run offline, without network access or an API key (C-38).
- Keep generated Java output self-contained: package declaration, imports, and class names derived from the feature name.
- Keep the Page class and the Test class in separate `.java` files for export.
- Java download UI: show individual download buttons for the Page `.java` and the Test `.java`, plus one `.zip` bundle button containing both files. The zip uses the same file names as the individual downloads.

### Commands

Streamlit app (repository root):

- Start: `./run.sh` (checks `.venv/`, serves on `127.0.0.1:8501`). Or `.venv/bin/streamlit run app.py`.
- Tests (offline, no key): `.venv/bin/python -m unittest discover -s tests -v`.

Backend (`spring-backend/`, Java 21, Maven, Docker for Chroma):

- Vector store: `docker run -d --name testforge-chroma -p 8000:8000 -v testforge-chroma-data:/data chromadb/chroma:1.5.10.dev326`.
- Start the backend on `127.0.0.1:8090`: `mvn -B spring-boot:run`. Needs `OPENROUTER_API_KEY` in the environment or `.env`.
- Offline tests (no key, no network, C-38): `mvn -B test`.
- Live checks (opt-in, need Docker, Chromium, and a key): `TESTFORGE_LIVE=1 mvn -B test -Dtest=<LiveIT class>`. The class list is in `spring-backend/README.md`.
- End-to-end: start Chroma, then the backend, then the Streamlit app. The "Knowledge and Agent" tab talks to the backend. Quickstart steps are in `specs/001-spring-rag-agent/quickstart.md`, and results are in `specs/001-spring-rag-agent/validation-results.md`.
