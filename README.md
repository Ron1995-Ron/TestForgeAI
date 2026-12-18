# TestForge AI

TestForge AI turns a user story into test artifacts, and can answer questions about your own project documents.

It has three parts:

1. **Manual test cases** (Streamlit app): Positive, Negative, Edge, and Boundary cases in a table, exportable as CSV or Excel (`.xlsx`).
2. **Java Playwright automation** (Streamlit app): a Page Object Model pair, `<Feature>Page.java` and `<Feature>Test.java`, for JUnit 5 or TestNG. Download each file, or one ZIP bundle. The app can also compile and run them against a site you are authorised to test.
3. **Knowledge and Agent** (Streamlit app, backed by `spring-backend/`): upload your own project documents to a local knowledge base, search them, ask questions with citations, or have an agent inspect a page, write a Playwright test, and run it.

The output is a draft for a human to review.

It is built with Python, Streamlit, the OpenRouter API (through the `openai` SDK), and for part 3, a local Java 21 Spring Boot backend with a Chroma vector store.

## Requirements

- Python 3.14 (tested on 3.14.4). Python 3.11 or newer may also work, but this has not been tested.
- An OpenRouter API key from <https://openrouter.ai/keys>.
- Java (optional, only to compile the generated code yourself). The development compile check used JDK 21.
- For the **Knowledge and Agent** tab and the Java run feature: JDK 21, Maven 3.9 or later, and Docker (for Chroma). See [spring-backend/README.md](spring-backend/README.md).

## Setup

Run these commands from the project folder.

```bash
# 1. Create and activate a virtual environment
python3 -m venv .venv
source .venv/bin/activate          # Windows: .venv\Scripts\activate

# 2. Install the dependencies
pip install -r requirements.txt

# 3. Create your .env file from the template
cp .env.example .env               # Windows: copy .env.example .env
```

Open `.env` and replace the placeholder with your key:

```
OPENROUTER_API_KEY=sk-or-v1-...your key...
```

`.env` is listed in `.gitignore`, so your key is not committed. Never put the key in code or in `.env.example`. The backend reads the same `.env` file from the repository root.

## Run the app

The launcher checks for `.venv` and `.env`, then starts the app on <http://127.0.0.1:8501>:

```bash
./run.sh
```

`run.sh` needs a POSIX shell and the `.venv/bin` layout (macOS, Linux, or WSL). If `.env` is missing, it still starts the app, which then shows a missing-key alert. On Windows without WSL, run this command from the project folder instead:

```bash
.venv\Scripts\streamlit run app.py --server.address 127.0.0.1 --server.port 8501
```

Then open <http://127.0.0.1:8501> in your browser.

## Run the backend (for the Knowledge and Agent tab)

The backend is optional. The first two tabs work without it. Start these in order, each in its own terminal:

```bash
# 1. Vector store (once per machine; the tag matches spring-backend/pom.xml)
docker run -d --name testforge-chroma -p 8000:8000 -v testforge-chroma-data:/data chromadb/chroma:1.5.10.dev326

# 2. Backend on 127.0.0.1:8090 (reads OPENROUTER_API_KEY from the environment or ../.env)
cd spring-backend
mvn -B spring-boot:run

# 3. The app, from the repository root, as above
./run.sh
```

The backend listens on loopback only. If it is not running, the **Knowledge and Agent** tab shows a clear alert and the rest of the app keeps working.

## Run the generated Java tests

The **Java Playwright POM** tab has a **Target URL** field and a **Run Playwright Tests** button. The button runs the generated Page and Test classes in headless Chromium against that URL, then shows:

- the overall status: PASSED, FAILED, BUILD_ERROR, TIMEOUT, TOOLCHAIN_MISSING, or ERROR;
- a table with one row per test method (PASS, FAIL, ERROR, or SKIPPED) and the failure message;
- the full console log, with stderr lines marked `[stderr]`.

Lines appear while the run is in progress.

### Requirements

- JDK 21 and Maven 3.9 or later on the `PATH`. Check with `java -version` and `mvn -v`.
- Network access on the first run, for Maven Central.
- Chromium for Playwright 1.47.0, installed once (see below).

### One-time browser install

Run this once from the project folder. It downloads Chromium 129 (build 1134), which Playwright 1.47.0 uses:

```bash
cd java_runner
mvn -B -ntp exec:java -e -Dexec.mainClass=com.microsoft.playwright.CLI -Dexec.args="install chromium"
cd ..
```

The Maven run creates `java_runner/target/`. That folder is git-ignored. The browser goes to the Playwright cache, `~/.cache/ms-playwright` on Linux and macOS, and it is shared by every run. The backend's browser tools use the same cache.

### Target URL and the run

- The Run button stays disabled until a suite has been generated and the Target URL is a valid `http://` or `https://` URL.
- **Only run generated code against sites you are authorised to test.** The app shows this notice above the button. The generated code runs on your machine.
- Each run is stopped after **120 seconds**, including the Maven start-up. The whole process tree is killed on timeout, and the status shows TIMEOUT.
- The app runs the suite under the framework it was generated with. Switching the framework toggle afterwards does not change it.
- The API key is not passed to the test process.

### Generated tests read the site from a system property

The Test class reads the site root from `testforge.baseUrl`:

```java
private static final String DEFAULT_BASE_URL = "http://localhost:8080";
private static final String BASE_URL = System.getProperty("testforge.baseUrl", DEFAULT_BASE_URL);
```

The app passes the Target URL as `-Dtestforge.baseUrl=<url>`. If you download a suite and run it yourself, the same property sets the site. Without it, the tests use `http://localhost:8080`. To run a downloaded suite against another site:

```bash
# In a new folder, copy java_runner/pom.xml and create src/test/java/<your package path>/
# containing the two .java files. Then, from that folder, run one of:
mvn -Pjunit5 -Dtestforge.baseUrl=https://your-app.example.com test
mvn -Ptestng -Dtestforge.baseUrl=https://your-app.example.com test
```

## Using the app

The app has three tabs.

1. **Settings (sidebar)**
   - **OpenRouter model:** a verified preset. Enter a **custom model ID** (`provider/model`) to override it.
   - **Java test framework:** JUnit 5 or TestNG.
   - **Java package:** defaults to `com.testforge.automation`. It is written as the `package` line of both generated files.
2. **Manual Test Cases and Java Playwright POM** (the first two tabs)
   - **Requirement (main page):** paste a user story and, optionally, the acceptance criteria. **Load Sample User Story** fills in a demo.
   - **Generate Test Suite:** runs both generators from one click.
   - **Manual Test Cases:** a table preview, plus **Download CSV** and **Download Excel (.xlsx)**. The CSV is UTF-8 with a byte-order mark, so Excel shows special characters correctly.
   - **Java Playwright POM:** one tab per file, with syntax highlighting and a **Download** button for each file. **Download ZIP Bundle** contains both files at the archive root.

   Download buttons do not call the model again.
3. **Knowledge and Agent** (needs the backend running)
   - **Add a document:** upload a Markdown, plain-text, or PDF file (up to 10 MB), choose a document type, and ingest it. Re-ingesting an unchanged file adds nothing.
   - **Search the knowledge base:** a query and a Top K from 1 to 20. Results show the source, position, and score.
   - **Ask a question or generate tests:** in **Ask** mode, the answer cites its sources, or says the knowledge base does not contain the answer. In **Generate and run tests** mode, enter the user story, a target URL, a feature name, and the framework. The agent inspects the page, writes the test, runs it, and shows the result.

   The target URL in this tab must be on the backend's allowlist. `localhost` and `127.0.0.1` are always allowed, so the backend's own test pages work without configuration.

## Tests

The Streamlit app tests run offline. They mock the OpenRouter client, so they need no API key and use no credits.

```bash
python -m unittest discover -s tests -v
```

The backend has its own offline suite, which also needs no key and no network:

```bash
cd spring-backend
mvn -B test
```

Live checks that call OpenRouter, Chroma, or Chromium are opt-in. They are not part of the default test run. Set `TESTFORGE_LIVE=1` and use the commands in [spring-backend/README.md](spring-backend/README.md).

## Project layout

```
app.py                  Streamlit UI and session state only
services/llm_client.py  OpenRouter client, JSON parsing, validation, Java package handling
services/test_runner.py Runs generated Java with Maven in a temporary workspace (timeout, results)
services/backend_client.py HTTP client for spring-backend (ingest, search, chat); never reads the key
java_runner/pom.xml     Maven template for the test runner (Playwright 1.47.0; JUnit 5 and TestNG profiles)
prompts/test_prompts.py Prompt text and builders (no I/O)
run.sh                  Launcher: checks .venv, starts the app on 127.0.0.1:8501
utils/exporter.py       CSV, Excel, and Java/ZIP export helpers (no I/O beyond bytes)
spring-backend/         Java 21 Spring Boot backend: ingestion, search, grounded answers, and the test agent
tests/                  Offline unit and smoke tests
specs/                  Spec Kit documents: constitution, spec, plan, tasks, quickstart, validation results
CLAUDE.md               Project rules for AI-assisted development
```

The design lives in `specs/`. Start with `specs/constitution.md`, then `specs/spec.md`. The backend's design is in `specs/001-spring-rag-agent/`, and its results are in `specs/001-spring-rag-agent/validation-results.md`.

## Security notes

- The API key is read from `.env` only. It is never shown in the UI or in error messages.
- Generated spreadsheets prefix cells that start with `=`, `+`, `-`, `@`, a tab, or a carriage return with an apostrophe. This stops spreadsheet apps from running them as formulas. The app's table shows the original text.
- Model output is validated against a fixed schema before the app uses it. Generated Java is checked for the correct class names, a single package line, the right test framework, no `Thread.sleep`, and no hardcoded URL. The base URL comes only from `testforge.baseUrl`.
- **Generated code runs locally, under limits.** The Run button compiles and runs the generated Java in a new temporary folder that is removed afterwards. The child process does not receive `OPENROUTER_API_KEY`, and each run is stopped after 120 seconds. Use it only against sites you are authorised to test.
- **The backend binds to loopback only** (`127.0.0.1:8090`). Its logs record source names, counts, and error types, never document text, questions, or the key.
- **Demo use only.** The backend's test runner runs generated code with your OS privileges and unrestricted network and file access. The backend logs this notice at startup. Do not share the backend, or run it on a shared machine, without a container sandbox.

## Known limitations

- **Model access depends on your OpenRouter account.** An organisation guardrail can block a model, and the app then shows the HTTP 404 message from OpenRouter. The presets are `anthropic/claude-haiku-5.5` (default) and `anthropic/claude-sonnet-5.5`. Other curated models are not shown, because the test workspace blocked them or their slugs are not in the catalogue. To use another model, enter its ID in the custom model field.
- **Generated tests are drafts.** Locators and assertions are inferred from the story, not from a running application. Review them before you run them.
- **Run results depend on the locators.** A generated test fails when its locator or expected text does not match the real page. A FAILED run against your site usually means the locators need review, not that the app is broken.
- **Run is local only.** Generated Java runs on the machine that runs the app. The Maven and Playwright runs need network access on first use. Killing the process tree on timeout is tested on Linux. Windows has not been tested for that path.
- **Generated Java needs a Playwright project.** The code targets Playwright for Java, with JUnit 5 or TestNG. It compiles against Playwright 1.47.0, JUnit Jupiter API 5.10.2, and TestNG 7.10.2 in a check run during development.

### Knowledge and Agent (backend) limitations

- **Demo scope.** The backend is for one local machine. It is not hardened for shared or networked use. Its test runner has no sandbox.
- **Unrelated questions can return low-score hits.** The retrieval floor is 0.20, and it is kept as set. A query with no real match can still return passages that score just above 0.20. The answer step then abstains if no passage supports an answer. Search results show their scores so you can judge them.
- **Answer accuracy on answerable questions is not measured by an automated test.** The golden set checks abstention on unanswerable questions (20 of 20) and retrieval hit rate (30 of 30). It does not measure how often a supported answer is correct.
- **Generated test data can be invented.** When the request gives no credentials, the agent may write placeholder credentials into a generated test. Check the test data before you run it.
- **No browser click-through of the Streamlit tab.** The tab was checked with headless app tests and a scripted client path. The file uploader was exercised through the same client call the app makes, not by clicking in a browser.
- **Response time was checked with a scripted run, not a first-time user.** A scripted ingest, search, and two questions took 8.6 seconds. This is not a measure of how long a new user takes.
- **The invalid-validation path is tested offline only.** A generated test set with two `package` lines returns `422 VALIDATION_FAILED`. This is covered by unit tests, not by a live request, because the model chooses the sources.
- **Live checks need Docker, Chromium, and a key.** They are opt-in and are not part of the default test run.
- **Windows process-tree kill is untested** for the backend's test runner, as for the app's.

For the full list of checks and deviations, see [specs/001-spring-rag-agent/validation-results.md](specs/001-spring-rag-agent/validation-results.md).
