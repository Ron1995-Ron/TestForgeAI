# TestForge AI

TestForge AI turns a user story into two things:

1. **Manual test cases**: Positive, Negative, Edge, and Boundary cases in a table, exportable as CSV or Excel (`.xlsx`).
2. **Java Playwright automation**: a Page Object Model pair, `<Feature>Page.java` and `<Feature>Test.java`, for JUnit 5 or TestNG, downloadable as separate files or as one ZIP bundle.

The output is a draft for a human to review.

It is built with Python, Streamlit, and the OpenRouter API (through the `openai` SDK).

## Requirements

- Python 3.14 (tested on 3.14.4). Python 3.11 or newer may also work, but this has not been tested.
- An OpenRouter API key from <https://openrouter.ai/keys>.
- Java (optional, only to compile the generated code yourself). The development compile check used JDK 21.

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

`.env` is listed in `.gitignore`, so your key is not committed. Never put the key in code or in `.env.example`.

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

The Maven run creates `java_runner/target/`. That folder is git-ignored. The browser goes to the Playwright cache, `~/.cache/ms-playwright` on Linux and macOS, and it is shared by every run.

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

1. **Settings (sidebar)**
   - **OpenRouter model:** a verified preset. Enter a **custom model ID** (`provider/model`) to override it.
   - **Java test framework:** JUnit 5 or TestNG.
   - **Java package:** defaults to `com.testforge.automation`. It is written as the `package` line of both generated files.
2. **Requirement (main page):** paste a user story and, optionally, the acceptance criteria. **Load Sample User Story** fills in a demo.
3. **Generate Test Suite:** runs both generators from one click.
4. **Results:**
   - **Manual Test Cases:** a table preview, plus **Download CSV** and **Download Excel (.xlsx)**. The CSV is UTF-8 with a byte-order mark, so Excel shows special characters correctly.
   - **Java Playwright POM:** one tab per file, with syntax highlighting and a **Download** button for each file. **Download ZIP Bundle** contains both files at the archive root.

Download buttons do not call the model again.

## Tests

The tests run offline. They mock the OpenRouter client, so they need no API key and use no credits.

```bash
python -m unittest discover -s tests -v
```

## Project layout

```
app.py                  Streamlit UI and session state only
services/llm_client.py  OpenRouter client, JSON parsing, validation, Java package handling
services/test_runner.py Runs generated Java with Maven in a temporary workspace (timeout, results)
java_runner/pom.xml     Maven template for the test runner (Playwright 1.47.0; JUnit 5 and TestNG profiles)
prompts/test_prompts.py Prompt text and builders (no I/O)
run.sh                  Launcher: checks .venv, starts the app on 127.0.0.1:8501
utils/exporter.py       CSV, Excel, and Java/ZIP export helpers (no I/O beyond bytes)
tests/                  Offline unit and smoke tests
specs/                  Spec Kit documents: constitution, spec, plan, tasks
CLAUDE.md               Project rules for AI-assisted development
```

The design lives in `specs/`. Start with `specs/constitution.md`, then `specs/spec.md`.

## Security notes

- The API key is read from `.env` only. It is never shown in the UI or in error messages.
- Generated spreadsheets prefix cells that start with `=`, `+`, `-`, `@`, a tab, or a carriage return with an apostrophe. This stops spreadsheet apps from running them as formulas. The app's table shows the original text.
- Model output is validated against a fixed schema before the app uses it. Generated Java is checked for the correct class names, a single package line, the right test framework, no `Thread.sleep`, and no hardcoded URL. The base URL comes only from `testforge.baseUrl`.
- **Generated code runs locally, under limits.** The Run button compiles and runs the generated Java in a new temporary folder that is removed afterwards. The child process does not receive `OPENROUTER_API_KEY`, and each run is stopped after 120 seconds. Use it only against sites you are authorised to test.

## Known limitations

- **Model access depends on your OpenRouter account.** An organisation guardrail can block a model, and the app then shows the HTTP 404 message from OpenRouter. At the time of writing, only `anthropic/claude-sonnet-5.5` is listed as a preset, because the other curated models were blocked for the test workspace. To use another model, enter its ID in the custom model field.
- **Generated tests are drafts.** Locators and assertions are inferred from the story, not from a running application. Review them before you run them.
- **Run results depend on the locators.** A generated test fails when its locator or expected text does not match the real page. A FAILED run against your site usually means the locators need review, not that the app is broken.
- **Run is local only.** Generated Java runs on the machine that runs the app. The Maven and Playwright runs need network access on first use. Killing the process tree on timeout is tested on Linux. Windows has not been tested for that path.
- **Generated Java needs a Playwright project.** The code targets Playwright for Java, with JUnit 5 or TestNG. It compiles against Playwright 1.47.0, JUnit Jupiter API 5.10.2, and TestNG 7.10.2 in a check run during development.
