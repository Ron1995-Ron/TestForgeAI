"""TestForge AI: Streamlit entry point.

Covers: FR-1.1 to FR-1.7, FR-2.4, FR-2.5, FR-3.2 to FR-3.4, FR-4.1 to FR-4.6,
FR-5.1 to FR-5.8, FR-5.10, FR-5.11, FR-036. Constitution C-02 to C-04, C-24, C-27, C-28.

This file handles UI widgets and st.session_state only. It holds no prompt text and
makes no OpenRouter calls. It imports services/ and utils/ and nothing else from the
project. It starts no process: running generated Java goes through
services.test_runner.run_generated_suite (C-27). The backend panel reaches spring-backend
only through services.backend_client (B-060).
"""

from __future__ import annotations

import time

import streamlit as st

from services.llm_client import (
    DEFAULT_MODELS,
    JAVA_PACKAGE_DEFAULT,
    LLMError,
    MalformedLLMOutputError,
    generate_java_pom,
    generate_manual_test_cases,
    get_client,
    load_api_key,
    resolve_model,
    validate_java_package,
)
from services.backend_client import (
    BACKEND_URL,
    BackendFailure,
    ChatResult,
    SearchResult,
    chat,
    ingest_document,
    search,
)
from services.test_runner import RunStatus, run_generated_suite, validate_target_url
from utils.exporter import (
    build_java_bundle,
    dataframe_to_csv_bytes,
    dataframe_to_xlsx_bytes,
    java_files,
    manual_cases_to_dataframe,
)

FRAMEWORKS: tuple[str, ...] = ("JUnit 5", "TestNG")

# Demo input for the Load Sample button (FR-1.7). This is user-story data, not prompt text.
SAMPLE_STORY = (
    "As a registered shopper, I want to sign in with my email and password "
    "so that I can view my order history."
)
SAMPLE_ACCEPTANCE_CRITERIA = (
    "- Sign-in requires a valid email address and a password of 8 to 64 characters.\n"
    "- Five failed attempts within 15 minutes lock the account for 30 minutes.\n"
    "- Incorrect credentials show a generic message that does not say which field was wrong.\n"
    "- A successful sign-in opens the order history page."
)

# FR-5.2: the authorisation notice shown above the Run button.
RUN_CAUTION = (
    "Run Playwright Tests executes the generated Java on this machine against the target "
    "URL. Only run it against sites that your organisation has authorised you to test."
)
LIVE_UPDATE_SECONDS = 0.25   # throttle for the live log (FR-5.5)
LIVE_TAIL_LINES = 300        # the live view shows the newest lines; the full log is kept

_RESULT_KEYS: dict[str, object] = {
    "manual_cases": None,
    "manual_warnings": [],
    "java_result": None,
    "manual_error": None,
    "java_error": None,
    "manual_raw_output": None,
    "java_raw_output": None,
    "input_errors": [],
    "run_result": None,
    "run_log": "",
    "run_error": None,
    "run_target_url": "",
}

# Backend panel (FR-036). The UI shows friendly framework names; the API takes the enum codes.
BACKEND_FRAMEWORK_CODES: dict[str, str] = {"JUnit 5": "JUNIT5", "TestNG": "TESTNG"}
DOC_TYPES: tuple[str, ...] = (
    "QA_SPECIFICATION", "ACCEPTANCE_CRITERIA", "API_DOCUMENTATION", "PAGE_OBJECT_REFERENCE", "OTHER",
)
BACKEND_MODES: tuple[str, ...] = ("Ask a question", "Generate and run tests")
# Each section keeps one value: a typed result, a BackendFailure, or None before the first action.
_BACKEND_KEYS: dict[str, object] = {"backend_ingest": None, "backend_search": None, "backend_chat": None}


# --------------------------------------------------------------------------- #
# Session state
# --------------------------------------------------------------------------- #


def _init_state() -> None:
    """Set defaults once per session. Widgets read their values from these keys."""
    defaults: dict[str, object] = {
        "story_text": "",
        "acceptance_criteria": "",
        "model_preset": DEFAULT_MODELS[0] if DEFAULT_MODELS else None,
        "custom_model_id": "",
        "framework": FRAMEWORKS[0],
        "java_package": JAVA_PACKAGE_DEFAULT,
        "target_url": "",
        "backend_source_name": "",
        "backend_doc_type": "OTHER",
        "backend_query": "",
        "backend_k": 5,
        "backend_mode": BACKEND_MODES[0],
        "backend_message": "",
        "backend_target_url": "",
        "backend_framework": FRAMEWORKS[0],
        "backend_feature_name": "",
        "backend_java_package": JAVA_PACKAGE_DEFAULT,
        **_RESULT_KEYS,
        **_BACKEND_KEYS,
    }
    for key, value in defaults.items():
        st.session_state.setdefault(key, value)


def _clear_results() -> None:
    for key, value in _RESULT_KEYS.items():
        st.session_state[key] = list(value) if isinstance(value, list) else value


def _load_sample() -> None:
    """on_click callback: runs before widgets are rebuilt, so setting their keys is safe."""
    st.session_state.story_text = SAMPLE_STORY
    st.session_state.acceptance_criteria = SAMPLE_ACCEPTANCE_CRITERIA


# --------------------------------------------------------------------------- #
# Live input checks (inline errors while typing; the same checks gate the click)
# --------------------------------------------------------------------------- #


def _model_problem() -> str | None:
    try:
        resolve_model(st.session_state.model_preset, st.session_state.custom_model_id)
    except ValueError as exc:
        return str(exc)
    return None


def _package_problem() -> str | None:
    try:
        validate_java_package(st.session_state.java_package)
    except ValueError as exc:
        return str(exc)
    return None


def _api_key_problem() -> str | None:
    try:
        load_api_key()
    except LLMError as exc:
        return str(exc)
    return None


def _target_url_problem() -> str | None:
    """Inline error for a non-blank Target URL that fails validation (FR-5.1, AC-18)."""
    url = st.session_state.target_url
    if not url.strip():
        return None
    try:
        validate_target_url(url)
    except ValueError as exc:
        return str(exc)
    return None


def _run_blocked_reason() -> str | None:
    """Why Run Playwright Tests is disabled, or None when it may run (FR-5.1, FR-5.2)."""
    if st.session_state.java_result is None:
        return "Generate a Java suite first."
    if not st.session_state.target_url.strip():
        return "Enter a target URL to enable this action."
    return _target_url_problem()


# --------------------------------------------------------------------------- #
# Generation (one action, two generators; each isolated, FR-1.6 and FR-4.6)
# --------------------------------------------------------------------------- #


def _run_generation() -> None:
    _clear_results()

    story = st.session_state.story_text.strip()
    acceptance = st.session_state.acceptance_criteria.strip()

    problems: list[str] = []
    if not story:
        problems.append("Enter a user story or feature requirement before generating.")
    try:
        model = resolve_model(st.session_state.model_preset, st.session_state.custom_model_id)
    except ValueError as exc:
        model = None
        problems.append(str(exc))
    try:
        package = validate_java_package(st.session_state.java_package)
    except ValueError as exc:
        package = None
        problems.append(str(exc))
    if problems:
        st.session_state.input_errors = problems  # blocks the whole action, no API call
        return

    try:
        client = get_client(load_api_key())
    except LLMError as exc:
        st.session_state.input_errors = [str(exc)]
        return

    framework = st.session_state.framework
    with st.spinner("Generating test suite. This can take a minute..."):
        try:
            cases, warnings = generate_manual_test_cases(
                client, model=model, story=story, acceptance_criteria=acceptance)
            st.session_state.manual_cases = cases
            st.session_state.manual_warnings = warnings
        except MalformedLLMOutputError as exc:
            st.session_state.manual_error = str(exc)
            st.session_state.manual_raw_output = exc.raw_output
        except LLMError as exc:
            st.session_state.manual_error = str(exc)

        try:
            code = generate_java_pom(
                client, model=model, story=story, acceptance_criteria=acceptance,
                framework=framework, java_package=package)
            st.session_state.java_result = {
                **code,
                "framework": framework,
                "java_package": package,
            }
        except MalformedLLMOutputError as exc:
            st.session_state.java_error = str(exc)
            st.session_state.java_raw_output = exc.raw_output
        except LLMError as exc:
            st.session_state.java_error = str(exc)


# --------------------------------------------------------------------------- #
# Test execution (FR-5.3 to FR-5.7, FR-5.10). Runs only from the Run button.
# --------------------------------------------------------------------------- #


def _status_for(result_status: RunStatus) -> tuple[str, str]:
    """Return (status label, st.status state) for a finished run."""
    if result_status is RunStatus.PASSED:
        return "Tests passed", "complete"
    return f"Tests did not pass: {result_status.value}", "error"


def _run_tests() -> None:
    """Run the generated suite under the framework it was generated with (FR-5.8, AC-27).
    Lines are shown live on this script thread (AC-23). The full result is kept in
    session state (FR-5.11). No OpenRouter call is made (AC-26)."""
    suite = st.session_state.java_result
    url = st.session_state.target_url.strip()
    st.session_state.run_result = None
    st.session_state.run_error = None
    st.session_state.run_log = ""
    st.session_state.run_target_url = url

    lines: list[str] = []
    last_update = 0.0
    with st.status("Running Playwright tests...", expanded=True) as status:
        live = st.empty()

        def on_output(stream: str, line: str) -> None:
            nonlocal last_update
            lines.append(f"[stderr] {line}" if stream == "stderr" else line)
            now = time.monotonic()
            if now - last_update >= LIVE_UPDATE_SECONDS:
                live.code("\n".join(lines[-LIVE_TAIL_LINES:]), language="text")
                last_update = now

        try:
            result = run_generated_suite(
                feature_name=suite["feature_name"],
                page_class_code=suite["page_class_code"],
                test_class_code=suite["test_class_code"],
                java_package=suite["java_package"],
                framework=suite["framework"],
                target_url=url,
                on_output=on_output,
            )
        except Exception as exc:  # C-24: show the failure, never crash the page
            st.session_state.run_error = f"The test run could not finish: {exc}"
            status.update(label="Tests could not run", state="error", expanded=True)
            return

        live.code("\n".join(lines[-LIVE_TAIL_LINES:]), language="text")
        st.session_state.run_result = result
        st.session_state.run_log = result.log
        label, state = _status_for(result.status)
        status.update(label=label, state=state, expanded=state != "complete")


# --------------------------------------------------------------------------- #
# Rendering
# --------------------------------------------------------------------------- #


def _render_sidebar() -> None:
    with st.sidebar:
        st.header("Settings")

        if DEFAULT_MODELS:
            st.selectbox(
                "OpenRouter model",
                options=list(DEFAULT_MODELS),
                key="model_preset",
                help="Verified presets. A custom model ID below overrides this choice.",
            )
        else:
            st.caption("No verified presets are available. Enter a custom model ID.")
        st.text_input(
            "Custom model ID (optional)",
            key="custom_model_id",
            placeholder="provider/model-name",
            help="Used instead of the dropdown when filled in.",
        )
        if (problem := _model_problem()) is not None:
            st.error(problem)

        st.radio("Java test framework", options=list(FRAMEWORKS), key="framework",
                 horizontal=True)

        st.text_input(
            "Java package",
            key="java_package",
            help="Written as the package line of both generated .java files.",
        )
        if (problem := _package_problem()) is not None:
            st.error(problem)


def _render_requirement_inputs() -> None:
    st.subheader("Requirement")
    st.text_area(
        "User story",
        key="story_text",
        height=140,
        placeholder="As a <role>, I want <capability> so that <benefit>.",
    )
    st.text_area(
        "Acceptance criteria (optional)",
        key="acceptance_criteria",
        height=110,
        placeholder="- One criterion per line",
    )
    st.button("Load Sample User Story", on_click=_load_sample)


def _render_raw_output(raw: str | None) -> None:
    if raw:
        with st.expander("Show raw model output"):
            st.code(raw, language="json")


def _render_manual_tab() -> None:
    error = st.session_state.manual_error
    if error:
        st.error(error)
        _render_raw_output(st.session_state.manual_raw_output)

    cases = st.session_state.manual_cases
    if cases is None:
        if not error:
            st.info("Manual test cases appear here after you run Generate Test Suite.")
        return

    for warning in st.session_state.manual_warnings:
        st.warning(warning)

    df = manual_cases_to_dataframe(cases)
    st.dataframe(df, hide_index=True)

    csv_col, xlsx_col = st.columns(2)
    with csv_col:
        st.download_button(
            "Download CSV",
            data=dataframe_to_csv_bytes(df),
            file_name="test_cases.csv",
            mime="text/csv",
            on_click="ignore",
        )
    with xlsx_col:
        st.download_button(
            "Download Excel (.xlsx)",
            data=dataframe_to_xlsx_bytes(df),
            file_name="test_cases.xlsx",
            mime="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            on_click="ignore",
        )


def _render_run_summary() -> None:
    """Show the last run's outcome, per-test table, and full log (FR-5.6, FR-5.7, FR-5.11)."""
    error = st.session_state.run_error
    if error:
        st.error(error)

    result = st.session_state.run_result
    if result is None:
        return

    st.caption(
        f"Last run · framework: {result.framework} · "
        f"target: {st.session_state.run_target_url}"
    )
    if result.status is RunStatus.PASSED:
        st.success("PASSED: every test passed.")
    else:
        st.error(f"{result.status.value}: {result.reason}")

    if result.test_cases:
        rows = [
            {"Class": case.class_name, "Test": case.name,
             "Result": case.status, "Message": case.message}
            for case in result.test_cases
        ]
        st.dataframe(rows, hide_index=True)

    with st.expander("Full console log"):
        st.code(st.session_state.run_log or "(no output)", language="text")


def _render_run_section() -> None:
    """Target URL, authorisation notice, Run button, and the run summary (FR-5.1, FR-5.2)."""
    st.subheader("Run the generated tests")
    st.text_input(
        "Target URL (optional for generation, required to run)",
        key="target_url",
        placeholder="https://your-app.example.com",
        help="The site the generated tests run against. Passed to the tests as testforge.baseUrl.",
    )
    if (problem := _target_url_problem()) is not None:
        st.error(problem)

    st.warning(RUN_CAUTION)
    reason = _run_blocked_reason()
    if reason is not None and _target_url_problem() is None:
        st.caption(reason)
    if st.button("Run Playwright Tests", disabled=reason is not None,
                 key="run_playwright_tests"):
        _run_tests()
    _render_run_summary()


def _render_java_tab() -> None:
    error = st.session_state.java_error
    if error:
        st.error(error)
        _render_raw_output(st.session_state.java_raw_output)

    result = st.session_state.java_result
    if result is None:
        if not error:
            st.info("Java Playwright automation appears here after you run Generate Test Suite.")
        return

    _render_run_section()

    feature = result["feature_name"]
    files = java_files(feature, result["page_class_code"], result["test_class_code"])
    st.caption(f"Framework: {result['framework']} · Package: {result['java_package']}")

    page_tab, test_tab = st.tabs([files[0][0], files[1][0]])
    for tab, (file_name, data) in zip((page_tab, test_tab), files):
        with tab:
            source = data.decode("utf-8")
            st.code(source, language="java")
            st.download_button(
                f"Download {file_name}",
                data=data,
                file_name=file_name,
                mime="text/x-java-source",
                on_click="ignore",
                key=f"download-{file_name}",
            )

    bundle_name, bundle_bytes = build_java_bundle(
        feature, result["page_class_code"], result["test_class_code"])
    st.download_button(
        "Download ZIP Bundle",
        data=bundle_bytes,
        file_name=bundle_name,
        mime="application/zip",
        on_click="ignore",
    )


# --------------------------------------------------------------------------- #
# Backend panel: knowledge base, search, and agent (FR-036, B-062, B-063).
# Functions here reach spring-backend only through services/backend_client.py, never call
# the LLM client, and never touch the API key (C-03, C-28, C-30, B-060). Each failure is an
# st.error alert and the rest of the page keeps running (C-24).
# --------------------------------------------------------------------------- #


def _backend_failure_view(failure: BackendFailure) -> None:
    st.error(failure.message)
    if failure.code == "HOST_NOT_ALLOWED" and failure.allowed_hosts:
        st.caption(f"Allowed hosts: {', '.join(failure.allowed_hosts)}")


def _run_backend_ingest(upload) -> None:
    with st.spinner("Ingesting document..."):
        st.session_state.backend_ingest = ingest_document(
            upload.name, upload,
            source_name=st.session_state.backend_source_name or None,
            doc_type=st.session_state.backend_doc_type,
        )


def _render_backend_ingest_result(outcome: object) -> None:
    if isinstance(outcome, BackendFailure):
        _backend_failure_view(outcome)
    elif outcome is not None:
        st.success(f"Ingested {outcome.source}.")
        st.dataframe([{
            "Pieces": outcome.piece_count, "Added": outcome.added, "Unchanged": outcome.unchanged,
            "Removed": outcome.removed, "Doc type": outcome.doc_type,
            "Embedding model": outcome.embedding_model,
        }], hide_index=True)


def _render_backend_ingest() -> None:
    st.subheader("1. Add a document")
    upload = st.file_uploader("Document (Markdown, plain text, or PDF)",
                              type=["md", "txt", "pdf"], key="backend_upload")
    st.text_input("Source name (optional)", key="backend_source_name")
    st.selectbox("Document type", options=list(DOC_TYPES), key="backend_doc_type")
    if st.button("Ingest document", disabled=upload is None, key="backend_ingest_button"):
        _run_backend_ingest(upload)
    _render_backend_ingest_result(st.session_state.backend_ingest)


def _run_backend_search() -> None:
    with st.spinner("Searching..."):
        st.session_state.backend_search = search(
            st.session_state.backend_query, k=st.session_state.backend_k)


def _render_backend_hits(outcome: SearchResult) -> None:
    if not outcome.hits:
        st.info("No stored passage matched this query closely enough.")
        return
    st.dataframe([{
        "Source": hit.source, "Title": hit.title, "Position": hit.position,
        "Score": hit.score, "Passage": hit.text,
    } for hit in outcome.hits], hide_index=True)


def _render_backend_search() -> None:
    st.subheader("2. Search the knowledge base")
    st.text_input("Search query", key="backend_query")
    st.number_input("Top K (1 to 20)", min_value=1, max_value=20, step=1, key="backend_k")
    if st.button("Search", key="backend_search_button"):
        if st.session_state.backend_query:
            _run_backend_search()
        else:
            st.warning("Enter a search query first.")
    outcome = st.session_state.backend_search
    if isinstance(outcome, BackendFailure):
        _backend_failure_view(outcome)
    elif outcome is not None:
        _render_backend_hits(outcome)


def _backend_chat_problem(generating: bool) -> str | None:
    """Why the agent request cannot be sent yet, or None when it may be sent."""
    if not st.session_state.backend_message:
        return "Enter a question or requirement first."
    if generating and not st.session_state.backend_target_url:
        return "Enter the target URL to generate and run tests."
    if generating and not st.session_state.backend_feature_name:
        return "Enter a feature name to generate tests."
    return None


def _run_backend_chat(generating: bool) -> None:
    message = st.session_state.backend_message
    if generating:
        with st.spinner("Generating and running tests. This can take up to two minutes..."):
            st.session_state.backend_chat = chat(
                message, mode="TEST_GENERATION",
                target_url=st.session_state.backend_target_url,
                framework=BACKEND_FRAMEWORK_CODES[st.session_state.backend_framework],
                feature_name=st.session_state.backend_feature_name,
                java_package=st.session_state.backend_java_package,
            )
    else:
        with st.spinner("Searching the knowledge base and answering..."):
            st.session_state.backend_chat = chat(message, mode="ANSWER")


def _render_backend_answer(outcome: ChatResult) -> None:
    if outcome.abstained:
        st.info(outcome.answer)
    else:
        st.markdown(outcome.answer)
    if outcome.sources:
        with st.expander(f"Sources ({len(outcome.sources)})", expanded=True):
            st.dataframe([{
                "Source": cite.source, "Title": cite.title,
                "Position": cite.position, "Piece": cite.piece_id,
            } for cite in outcome.sources], hide_index=True)


def _render_backend_generated(outcome: ChatResult) -> None:
    if outcome.answer:
        st.markdown(outcome.answer)
    run = outcome.run
    if run is not None:
        if run.outcome == "PASSED":
            st.success("PASSED: every generated test passed.")
        else:
            st.error(run.outcome if run.reason is None else f"{run.outcome}: {run.reason}")
        if run.tests:
            st.dataframe([{
                "Class": test.class_name, "Test": test.name,
                "Result": test.status, "Message": test.message,
            } for test in run.tests], hide_index=True)
    suite = outcome.generated
    if suite is None:
        st.info("The agent did not return a test suite.")
    else:
        st.caption(f"Feature: {suite.feature_name} · Framework: {suite.framework} · "
                   f"Package: {suite.java_package}")
        st.code(suite.page_source, language="java")
        st.code(suite.test_source, language="java")
    if run is not None:
        with st.expander("Full console log"):
            st.code(run.output or "(no output)", language="text")
    if outcome.tool_calls:
        with st.expander("Agent steps"):
            st.dataframe([{
                "Tool": call.tool, "Arguments": call.arguments_summary, "Outcome": call.outcome,
            } for call in outcome.tool_calls], hide_index=True)


def _render_backend_agent() -> None:
    st.subheader("3. Ask a question or generate tests")
    mode = st.radio("Mode", options=list(BACKEND_MODES), key="backend_mode", horizontal=True)
    generating = mode == BACKEND_MODES[1]
    if generating:
        st.text_area("User story or feature requirement", key="backend_message", height=120)
        st.text_input("Target URL (must be on the backend allowlist)", key="backend_target_url",
                      placeholder="https://your-app.example.com/login")
        st.radio("Java test framework", options=list(FRAMEWORKS), key="backend_framework",
                 horizontal=True)
        st.text_input("Feature name", key="backend_feature_name")
        st.text_input("Java package", key="backend_java_package")
        button_label = "Generate and run tests"
    else:
        st.text_area("Question", key="backend_message", height=100)
        button_label = "Ask"
    if st.button(button_label, key="backend_chat_button"):
        problem = _backend_chat_problem(generating)
        if problem is None:
            _run_backend_chat(generating)
        else:
            st.warning(problem)

    outcome = st.session_state.backend_chat
    if isinstance(outcome, BackendFailure):
        _backend_failure_view(outcome)
    elif outcome is not None and outcome.mode == "TEST_GENERATION":
        _render_backend_generated(outcome)
    elif outcome is not None:
        _render_backend_answer(outcome)


def _render_backend_panel() -> None:
    st.caption(f"Talks to spring-backend at {BACKEND_URL}. Start the backend before you use this tab.")
    _render_backend_ingest()
    st.divider()
    _render_backend_search()
    st.divider()
    _render_backend_agent()


def main() -> None:
    st.set_page_config(page_title="TestForge AI", layout="wide")
    _init_state()
    _render_sidebar()

    st.title("TestForge AI")
    st.caption(
        "Turn a user story into manual test cases and Java Playwright "
        "Page Object Model automation."
    )

    if (problem := _api_key_problem()) is not None:
        st.error(problem)

    _render_requirement_inputs()

    if st.button("Generate Test Suite", type="primary"):
        _run_generation()
    for problem in st.session_state.input_errors:
        st.error(problem)

    st.divider()
    manual_tab, java_tab, backend_tab = st.tabs(
        ["Manual Test Cases", "Java Playwright POM", "Knowledge and Agent"])
    with manual_tab:
        _render_manual_tab()
    with java_tab:
        _render_java_tab()
    with backend_tab:
        _render_backend_panel()


main()
