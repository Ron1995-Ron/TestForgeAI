# Feature Specification — TestForge AI

Status: Approved v1, Revisions 2 to 6. Revision 7 (FR-3.7, FR-5, AC-18 to AC-29) is approved (see §7 Revision Log). T007 is implemented. T008 and T009 have not started.
Governed by: `specs/constitution.md`.
Technical design: `specs/plan.md`. Implementation checklist: `specs/tasks.md`.

## 1. Purpose and Why

QA engineers receive user stories and acceptance criteria but spend hours turning them into manual test cases and then into Java Playwright automation. TestForge AI takes the story as input and produces:

1. Structured manual test cases, ready to share or import into a test management tool.
2. Java Playwright Page Object Model (POM) scripts, ready to drop into a Maven or Gradle project.

The output is a draft for a human to review. It is not a replacement for review.

## 2. Users

- QA engineers and SDETs who write manual and automated tests.
- Developers who want a first pass at regression tests for a feature.

## 3. Functional Requirements

### FR-1 User Inputs

- **FR-1.1** The main page MUST provide a multi-line **User Story / Acceptance Criteria** text area. The story field MUST be required: generation is blocked with a message if it is empty or whitespace only.
- **FR-1.2** The sidebar MUST provide an **OpenRouter model selector**: a dropdown of preset models plus a **Custom model ID** text input. If the custom field is non-empty, it overrides the dropdown. Custom IDs MUST match the `provider/model` format (for example, `vendor/model-name`); an invalid ID MUST show an inline error and block generation. The preset list is the curated set in §6, item 1; only presets whose slugs are confirmed on OpenRouter's live `/api/v1/models` catalogue are shown (AC-17).
- **FR-1.3** The sidebar MUST provide a **Java test framework** toggle with two options: **JUnit 5** and **TestNG**. The default is JUnit 5.
- **FR-1.4** Changing a sidebar control MUST NOT clear previously generated results. Only a new generation request replaces them.
- **FR-1.6** One primary **Generate Test Suite** action MUST run both generators (FR-2.1 and FR-3.1) from a single click, showing a spinner while they run. Results appear in two tabs: **Manual Test Cases** and **Java Playwright POM**. Input validation (story, model ID, Java package) runs first. If any check fails, the whole action is blocked and no API call is made.
- **FR-1.7** A **Load Sample User Story** button MUST fill the story and acceptance-criteria fields with a demo story, so the app can be tried without typing.
- **FR-1.5** The sidebar MUST provide a **Java package** text input, defaulting to `com.testforge.automation`. The value MUST be a valid Java package name: dot-separated segments, each starting with a lowercase letter and containing only lowercase letters, digits, or underscores, and no segment may be a Java reserved keyword. An invalid value MUST show an inline error and block Java generation (AC-16). The value is applied to both generated `.java` files (FR-3.6).

### FR-2 Manual Test Case Generation

- **FR-2.1** The **Generate Test Suite** action (FR-1.6) MUST send the story and acceptance criteria to the selected model and request test cases in four categories: **Positive**, **Negative**, **Edge**, and **Boundary**.
- **FR-2.2** Results MUST be rendered in a table with exactly these columns, in this order:

  | Column | Meaning |
  |---|---|
  | `Test ID` | Unique identifier, for example `TC-001` |
  | `Category` | One of `Positive`, `Negative`, `Edge`, `Boundary` |
  | `Title` | Short description of what is tested |
  | `Preconditions` | State required before the test starts |
  | `Steps` | Numbered steps, one per line (for example `1. Open ...` newline `2. Enter ...`) |
  | `Expected Result` | The observable outcome that means pass |

- **FR-2.3** If the model response omits one of the four categories, the table MUST still render and a non-blocking warning MUST name the missing categories.
- **FR-2.4** A **Download CSV** button MUST export the table as UTF-8 with a byte-order mark, so Excel opens special characters correctly.
- **FR-2.5** A **Download Excel (.xlsx)** button MUST export the same table as a single sheet named `Test Cases`, with a header row.

### FR-3 Java Playwright Generation

- **FR-3.1** The **Generate Test Suite** action (FR-1.6) MUST send the story, acceptance criteria, and selected framework to the selected model and request two classes: a Page class and a Test class.
- **FR-3.2** Results MUST be shown in two code tabs, **Page** and **Test**, each with Java syntax highlighting.
- **FR-3.3** The file names MUST be `<Feature>Page.java` and `<Feature>Test.java`, where `<Feature>` is the PascalCase feature name the model returns (for example, `LoginPage.java` and `LoginTest.java`).
- **FR-3.4** Three download buttons MUST be shown:
  - **Download Page.java** — the Page class alone.
  - **Download Test.java** — the Test class alone.
  - **Download ZIP Bundle** — a single archive named `<Feature>Automation.zip` containing `<Feature>Page.java` and `<Feature>Test.java` at the archive root.
- **FR-3.5** The generated code MUST follow every rule in `specs/constitution.md` section 3 (C-11 to C-16).
- **FR-3.6** Both `<Feature>Page.java` and `<Feature>Test.java` MUST contain exactly one `package` declaration, equal to the FR-1.5 Java package value. The model's package line is corrected to the configured value, not trusted. The zip bundle (FR-3.4) contains the same corrected files.
- **FR-3.7** (Revision 7) The generated Test class MUST read the target site from the system property `testforge.baseUrl` (for example `System.getProperty("testforge.baseUrl")`) and MUST NOT hardcode a host or URL. The Page class receives its `Page` from the Test class and does not hardcode a host either. When the property is missing or blank, the Test class falls back to `http://localhost:8080`, declared once as the `DEFAULT_BASE_URL` constant. A downloaded suite therefore runs standalone against a local app on that port. `-Dtestforge.baseUrl=<url>` overrides the fallback.

### FR-4 Error Handling

- **FR-4.1** If `OPENROUTER_API_KEY` is missing or empty, the app MUST show an error alert that says the key is missing and names the `.env` file. It MUST NOT crash.
- **FR-4.2** If the model returns output that is not valid JSON, or that fails the schema checks in `specs/plan.md`, the app MUST show an error alert: "The model returned an unexpected response. Try again or choose a different model." The raw output MAY be shown in a collapsed expander for debugging.
- **FR-4.3** If OpenRouter returns an HTTP error, the app MUST show an alert with the status code and a short reason. A rate-limit response (HTTP 429) MUST suggest waiting and retrying. The alert MUST NOT include the API key.
- **FR-4.4** All errors MUST be shown in the UI. They MUST NOT appear only in the terminal.
- **FR-4.5** While a request is in flight, the Generate Test Suite action MUST show a spinner with a status message.
- **FR-4.6** Each generator's error is shown in its own tab. A failure in one generator MUST NOT hide the other generator's result.

### FR-5 Live Test Execution (Revision 7)

- **FR-5.1** The **Java Playwright POM** tab MUST provide an optional **Target URL** text input. The value MUST be an absolute `http://` or `https://` URL with a host. A blank or invalid value shows an inline error and disables the Run action. Generation (FR-1.6) does not need a Target URL.
- **FR-5.2** The Java POM tab MUST provide a **Run Playwright Tests** button. It is enabled only when a Java suite has been generated and the Target URL is valid. A caution line above the button MUST say that the generated code runs on this machine against the Target URL, and that it should only be run against sites the user is authorised to test.
- **FR-5.3** On click, the app MUST write the two generated `.java` files into a new, empty runner workspace, under the configured Java package path. The bytes MUST be the same bytes the individual downloads produce (FR-3.4, AC-15).
- **FR-5.4** The suite MUST run through Maven, using the `java_runner/pom.xml` template. The Target URL is passed to the test JVM as the system property `testforge.baseUrl` (FR-3.7). The run is stopped after the **run timeout**, which defaults to 120 seconds. On timeout the whole process tree is killed and the result is TIMEOUT.
- **FR-5.5** While a run is in progress, stdout and stderr lines MUST appear in a log area as they are produced. stderr lines MUST be visually distinguished from stdout. The stored log is capped at 200,000 characters. If it is longer, the last part is kept and the log says it was truncated.
- **FR-5.6** When the run ends, the app MUST show an overall status and one row per test method with status PASS, FAIL, ERROR, or SKIPPED, plus the failure message for each failing test. Per-test results come from the Surefire report files, not from parsing console text.
- **FR-5.7** The run statuses are:
  - **PASSED**: Maven succeeded and no test failed.
  - **FAILED**: tests ran and at least one failed or errored.
  - **BUILD_ERROR**: the generated code did not compile.
  - **TIMEOUT**: the run exceeded the run timeout and was killed.
  - **TOOLCHAIN_MISSING**: `java` or `mvn` was not found on the PATH.
  - **ERROR**: any other failure before tests ran, such as a dependency download failure.

  Every status other than PASSED MUST show an error alert with a short reason. The full log is in an expander (FR-4.4, C-24).
- **FR-5.8** The run MUST use the framework the suite was generated with, and the UI MUST state which framework was used. Changing the framework toggle after generation does not change the run framework of an existing suite (FR-1.4).
- **FR-5.9** The child process MUST NOT receive `OPENROUTER_API_KEY` or any environment variable outside a fixed allowlist (C-07). The runner workspace is a new temporary directory and is removed after the run.
- **FR-5.10** A run MUST NOT call OpenRouter. Download buttons MUST NOT start a run (AC-14).
- **FR-5.11** Run results and logs stay in session state until the next run or the next Generate Test Suite action. Nothing is saved between sessions.

## 4. Acceptance Criteria

Each criterion can be checked by hand or by an automated test. The task that verifies it is listed in `specs/tasks.md`.

| ID | Criterion | Verified by |
|---|---|---|
| AC-01 | With an empty story, clicking Generate Test Suite shows a validation message and makes no API call. | T005 |
| AC-02 | An invalid custom model ID (no `/`) blocks generation and shows an inline error. | T002, T005 |
| AC-03 | A valid manual-test response renders a table whose columns exactly match FR-2.2, in that order. | T003, T004, T005 |
| AC-04 | The CSV download opens in Excel with no mojibake for non-ASCII characters. | T004, T006 |
| AC-05 | The Excel download contains one sheet named `Test Cases` with a header row and one row per test case. | T004, T006 |
| AC-06 | Java generation with JUnit 5 produces a Test class that imports `org.junit.jupiter.api.Test` and no TestNG imports. | T002, T006 |
| AC-07 | Java generation with TestNG produces a Test class that imports `org.testng.annotations.Test` and no JUnit imports. | T002, T006 |
| AC-08 | The bundle `.zip` contains exactly two entries, `<Feature>Page.java` and `<Feature>Test.java`, at the root, with the same content as the individual downloads. | T004, T006 |
| AC-09 | Generated Page source uses at least one of `getByRole(`, `getByLabel(`, `getByTestId(`, and contains no `Thread.sleep`. | T002, T006 |
| AC-10 | With `OPENROUTER_API_KEY` unset, the app loads, shows an error alert naming `.env`, and does not crash. | T005, T006 |
| AC-11 | A malformed (non-JSON) model response shows the FR-4.2 alert and the app keeps running. | T002, T005, T006 |
| AC-12 | An HTTP 429 from OpenRouter shows a rate-limit alert that does not contain the API key. | T002, T005, T006 |
| AC-13 | Changing the framework toggle after generation does not clear the existing results. | T005, T006 |
| AC-14 | Clicking a download button does not re-call the LLM. | T005, T006 |
| AC-15 | Both downloaded `.java` files, and the matching zip entries, contain exactly one `package` line equal to the sidebar Java package, even when the model returned a different package. | T002, T004, T006 |
| AC-16 | An invalid Java package (for example `Com.Bad`, `com..x`, `1abc`, `com.class`) shows an inline error and blocks the whole Generate Test Suite action with no API call. | T002, T005 |
| AC-17 | Every preset model in the dropdown has a slug confirmed on OpenRouter's live `/api/v1/models` catalogue, and accepts a test request from this workspace (a one-token request returns HTTP 200, not a guardrail 404). | T002, T005, T006 |
| AC-18 | A blank or non-http(s) Target URL shows an inline error, disables Run Playwright Tests, and starts no process. | T007, T008 |
| AC-19 | Run writes exactly the two generated `.java` files, under the configured package path, into a new workspace. Their bytes equal the individual downloads. | T007 |
| AC-20 | A suite in which every test passes shows overall PASSED and one PASS row per test method. | T007, T008, T009 |
| AC-21 | A suite with a failing test shows overall FAILED, a FAIL row with its failure message, and the log. | T007, T008, T009 |
| AC-22 | A run longer than the timeout is killed, including Maven's child JVM. The result is TIMEOUT and no process is left running. | T007, T009 |
| AC-23 | Stdout and stderr lines appear in the log before the process exits. stderr is visibly distinguished. | T007, T008, T009 |
| AC-24 | With `java` or `mvn` missing from the PATH, the result is TOOLCHAIN_MISSING, the alert names the missing tool, and the app does not crash. | T007, T008 |
| AC-25 | The child process environment does not contain `OPENROUTER_API_KEY`. | T007 |
| AC-26 | Clicking Run Playwright Tests makes no OpenRouter call. | T008 |
| AC-27 | After generating with JUnit 5, switching the toggle to TestNG and running still runs the JUnit 5 suite, and the UI says so. | T008 |
| AC-28 | The generated Test class reads `testforge.baseUrl` with the `DEFAULT_BASE_URL` fallback. The only http(s) string literal in generated sources is that constant in the Test class. | T009 |
| AC-29 | Generated code that does not compile shows BUILD_ERROR, with the compiler output in the log. | T007, T009 |

## 5. Out of Scope (v1)

- Saving run history between sessions, CI integration, and running one suite against several target URLs in one run. (Running generated tests from inside the app was brought into scope by Revision 7, FR-5.)
- Saving history or projects between sessions.
- Authentication, multi-user access, or hosting configuration.
- Importing user stories from Jira, Azure DevOps, or other trackers.
- Editing generated tests inside the app.
- Generating Gradle or Maven build files.

## 6. Resolved Decisions (Revision 2)

1. **Preset model list — resolved.** Curated presets, in dropdown order. All are subject to live verification in T002:
   1. `anthropic/claude-haiku-5.5` (default; first in the dropdown)
   2. `anthropic/claude-sonnet-5.5`
   3. `anthropic/claude-opus-5.5`
   4. `google/gemini-4-neon`
   5. `deepseek/deepseek-v4.1-flash`
   6. `nvidia/nemotron-3-ultra:free`

   T002 queries `GET /api/v1/models` and keeps only slugs that appear in the catalogue. A missing slug is dropped and reported in the T002 notes. It is not replaced with a guess. The custom model ID field stays available for any other model.

2. **Java package name — resolved.** Configurable sidebar text input, default `com.testforge.automation` (FR-1.5, FR-3.6).

## 7. Revision Log

- **Revision 2 (approved):**
  - Preset models: curated list in §6 item 1, verified against `/api/v1/models` in T002 (FR-1.2, AC-17).
  - Java package: configurable sidebar input with default `com.testforge.automation`. Added FR-1.5, FR-3.6, AC-15, AC-16.
  - Constitution C-09 and C-14 amended to match, per C-25.
- **Revision 6 (T006 live check):** AC-17 now also requires a successful test request from the workspace. The live check found that three of four presets are blocked by the organisation's OpenRouter guardrail (HTTP 404). `DEFAULT_MODELS` is reduced to `anthropic/claude-sonnet-5.5`. The other three stay in `CURATED_PRESET_MODELS`.
- **Revision 5 (requested in the T005 brief; approval pending review):**
  - One **Generate Test Suite** action replaces the two separate generate buttons (FR-1.6, FR-2.1, FR-3.1, AC-01, AC-16). Validation failures block the whole action.
  - Added **Load Sample User Story** (FR-1.7) and per-generator error isolation (FR-4.6).
  - Download label changed to **Download ZIP Bundle** (FR-3.4).
- **Revision 7 (approved by the user; all five decisions):**
  - Decision 1: live logs use `Popen` with streaming (FR-5.5).
  - Decision 2: run timeout is 120 seconds (FR-5.4).
  - Decision 3: the generated Test class reads `testforge.baseUrl`, with fallback `http://localhost:8080` when the property is missing or blank. This is the agent's choice of default for the approved fallback. `README.md` documents the override (FR-3.7, AC-28).
  - Decision 4: the Maven template `java_runner/pom.xml` (FR-5.4, plan §4.6).
  - Decision 5: constitution rule C-27 added (plan §8 item 8).
  - Added FR-3.7: the generated Test class reads the target site from the `testforge.baseUrl` system property. This changes what the model is asked to generate (plan §4.2, §5.2 rules 10 and 11).
  - Added FR-5 Live Test Execution: optional Target URL, Run Playwright Tests in the Java POM tab, streamed logs, per-test pass/fail, run statuses, and the safety caution (FR-5.1 to FR-5.11).
  - Added AC-18 to AC-29.
  - Removed "running generated tests from inside the app" from §5 Out of Scope.
  - Run timeout default is 120 seconds. The request suggested 60 seconds. A cold Maven run (dependency download, browser launch) needs more headroom. This is an open decision for approval.
