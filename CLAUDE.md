# CLAUDE.md — TestForge AI

## Project Overview

TestForge AI is a Python + Streamlit QA assistant. The user pastes a user story or feature requirement and the app generates:

1. **Manual test cases** — Positive, Negative, Edge, and Boundary cases, rendered in a table and exportable as CSV and Excel.
2. **Java Playwright Page Object Model (POM) automation scripts** — a Page class plus a JUnit 5 or TestNG Test class. Each class is exportable as its own `.java` file, and both are also available together as a single `.zip` bundle.

## Tech Stack

| Layer      | Technology                                                                 |
|------------|----------------------------------------------------------------------------|
| Language   | Python 3.14 (verified locally: `Python 3.14.4`)                            |
| Frontend   | Streamlit (`app.py`) — sidebar controls for OpenRouter model selection, JUnit 5 / TestNG framework toggle, and download buttons |
| LLM API    | OpenRouter, accessed through the `openai` Python SDK                       |
| Config     | `python-dotenv` loads `OPENROUTER_API_KEY` from `.env`                     |
| Exports    | `pandas` + `openpyxl` for CSV and Excel                                    |

Dependencies are listed in `requirements.txt`: `streamlit`, `openai`, `python-dotenv`, `pandas`, `openpyxl`.

## Folder Structure

```
TestForgeAI/
├── app.py                  # Streamlit entry point: UI, sidebar, download buttons
├── services/
│   ├── llm_client.py       # OpenRouter client wrapper (openai SDK)
│   └── test_runner.py      # Runs generated Java via Maven, with timeout and results (Revision 7, T007)
├── java_runner/
│   └── pom.xml             # Maven template for the test runner (Playwright 1.47.0; JUnit 5 / TestNG profiles)
├── prompts/
│   └── test_prompts.py     # Prompt templates for manual tests and Java POM generation
├── utils/
│   └── exporter.py         # CSV / Excel / .java file export helpers
├── tests/                  # unittest suite (added in T006)
├── specs/                  # Spec Kit documents — source of truth
│   ├── constitution.md     # Ground rules (C-01..C-26); read first
│   ├── spec.md             # Feature specification (the "what" and "why")
│   ├── plan.md             # Architecture, contracts, JSON schemas (the "how")
│   └── tasks.md            # Ordered implementation checklist T001..T009
├── run.sh                  # Launcher: checks .venv, starts the app on 127.0.0.1:8501
├── requirements.txt
├── .env.example            # Template: OPENROUTER_API_KEY=your_key_here
├── .env                    # Local secrets — never committed
├── .gitignore
└── CLAUDE.md
```

Responsibilities:
- `app.py` contains UI code only. It calls into `services/`, `prompts/`, and `utils/` and does not build prompts or call the API directly.
- `services/llm_client.py` is the only module that creates the OpenAI client or calls OpenRouter.
- `services/test_runner.py` is the only module that compiles or runs generated Java, and it does so under constitution rule C-27 (temporary workspace, no API key in the child environment, 120-second timeout).
- `prompts/test_prompts.py` holds prompt strings and builders only, with no I/O.
- `utils/exporter.py` converts generated data to CSV, Excel, and `.java` file bytes or strings. It also builds the `.zip` bundle that contains the Page class and Test class, using the standard-library `zipfile` module (no extra dependency).

## OpenRouter Setup Rules

- Use the `openai` SDK with `base_url="https://openrouter.ai/api/v1"`.
- Read the key from the environment after calling `load_dotenv()` from `python-dotenv`: `os.getenv("OPENROUTER_API_KEY")`.
- Never hardcode API keys or commit `.env`. `.env` is listed in `.gitignore`. `.env.example` is the only committed env file.
- If the key is missing, show a clear error in the Streamlit UI instead of crashing.
- Model IDs use OpenRouter's `provider/model` slug format. The model list comes from the sidebar selector. Do not hardcode a single model in multiple places.
- Keep all OpenRouter calls inside `services/llm_client.py`.

## Spec-Driven Development

This project is built with GitHub Spec Kit. The documents in `specs/` are the source of truth.

- **Before writing or changing any code, read [specs/constitution.md](specs/constitution.md).** Its rules (C-01 to C-26) are non-negotiable. Cite rule IDs when a change touches them.
- Feature requirements live in `specs/spec.md` (FR-*, AC-*). Technical contracts and JSON schemas live in `specs/plan.md`.
- Implementation proceeds through [specs/tasks.md](specs/tasks.md) in order (T001 → T006). Each change maps to a task ID, and each task is checked off only after its verification items pass.
- No Python source file is created until the four spec documents are approved.
- If implementation must diverge from a spec, update the spec first.

## Working Conventions

- Run locally with `streamlit run app.py`. Use a virtual environment in `.venv/` (git-ignored).
- Keep generated Java output self-contained: package declaration, imports, and class names derived from the feature name.
- Keep the Page class and the Test class in separate `.java` files for export.
- Java download UI: show individual download buttons for the Page `.java` and the Test `.java`, plus one `.zip` bundle button containing both files. The zip uses the same file names as the individual downloads.
