"""Pure export helpers for manual test cases and generated Java.

Covers: FR-2.2, FR-2.4, FR-2.5, FR-3.3, FR-3.4, FR-3.6, AC-03 to AC-05, AC-08, C-19.
Plan §4.3 (Revision 4).

No Streamlit, no LLM calls, and no file-system access: every function takes data
and returns data or bytes. app.py passes the results to st.download_button.
"""

from __future__ import annotations

import io
import re
import zipfile
from typing import Any, Iterable

import pandas as pd
from openpyxl.styles import Alignment, Font
from openpyxl.utils import get_column_letter

MANUAL_TEST_COLUMNS: tuple[str, ...] = (
    "Test ID",
    "Category",
    "Title",
    "Preconditions",
    "Steps",
    "Expected Result",
)

# Display column -> snake_case key in the validated model output (plan §5.1).
_KEY_FOR_COLUMN: dict[str, str] = {
    "Test ID": "test_id",
    "Category": "category",
    "Title": "title",
    "Preconditions": "preconditions",
    "Steps": "steps",
    "Expected Result": "expected_result",
}

SHEET_NAME = "Test Cases"
CSV_ENCODING = "utf-8-sig"  # UTF-8 with BOM, so Excel detects the encoding
CSV_LINE_TERMINATOR = "\r\n"

_FEATURE_NAME_PATTERN = re.compile(r"[A-Z][A-Za-z0-9]*")
_FORMULA_TRIGGERS: tuple[str, ...] = ("=", "+", "-", "@", "\t", "\r")
_MIN_COLUMN_WIDTH = 10
_MAX_COLUMN_WIDTH = 60


# --------------------------------------------------------------------------- #
# Manual test cases
# --------------------------------------------------------------------------- #


def steps_to_cell(steps: Iterable[str]) -> str:
    """Render steps as numbered lines: ["Open page", "Enter x"] -> "1. Open page\\n2. Enter x"."""
    return "\n".join(f"{number}. {step}" for number, step in enumerate(steps, start=1))


def manual_cases_to_dataframe(cases: list[dict[str, Any]]) -> pd.DataFrame:
    """Map validated snake_case cases to display columns, in MANUAL_TEST_COLUMNS order (FR-2.2).

    Raises ValueError if a case is missing a required key.
    """
    rows: list[dict[str, str]] = []
    for number, case in enumerate(cases, start=1):
        row: dict[str, str] = {}
        for column in MANUAL_TEST_COLUMNS:
            key = _KEY_FOR_COLUMN[column]
            if key not in case:
                raise ValueError(f"case {number} is missing '{key}'")
            value = case[key]
            row[column] = steps_to_cell(value) if column == "Steps" else str(value)
        rows.append(row)
    return pd.DataFrame(rows, columns=list(MANUAL_TEST_COLUMNS))


def _neutralise_cell(value: Any) -> Any:
    """Prefix formula-like text with an apostrophe so spreadsheets show it as text."""
    if isinstance(value, str) and value.startswith(_FORMULA_TRIGGERS):
        return "'" + value
    return value


def _export_frame(df: pd.DataFrame) -> pd.DataFrame:
    """Return a copy of df with formula-like cells neutralised (export only)."""
    return df.map(_neutralise_cell)


def dataframe_to_csv_bytes(df: pd.DataFrame) -> bytes:
    """UTF-8 with BOM (utf-8-sig), CRLF line endings, no index (FR-2.4, AC-04)."""
    buffer = io.BytesIO()
    _export_frame(df).to_csv(
        buffer,
        index=False,
        encoding=CSV_ENCODING,
        lineterminator=CSV_LINE_TERMINATOR,
    )
    return buffer.getvalue()


def dataframe_to_xlsx_bytes(df: pd.DataFrame) -> bytes:
    """One sheet named 'Test Cases' in an in-memory .xlsx, with styled header (FR-2.5, AC-05)."""
    export = _export_frame(df)
    buffer = io.BytesIO()
    with pd.ExcelWriter(buffer, engine="openpyxl") as writer:
        export.to_excel(writer, sheet_name=SHEET_NAME, index=False)
        _style_sheet(writer.sheets[SHEET_NAME], export)
    return buffer.getvalue()


def _style_sheet(ws: Any, df: pd.DataFrame) -> None:
    """Bold, frozen header; wrapped top-aligned body; widths fitted to content."""
    for cell in ws[1]:
        cell.font = Font(bold=True)
        cell.alignment = Alignment(vertical="center", wrap_text=True)
    for row in ws.iter_rows(min_row=2):
        for cell in row:
            cell.alignment = Alignment(vertical="top", wrap_text=True)
    ws.freeze_panes = "A2"

    for index, column in enumerate(df.columns, start=1):
        texts = [str(column)] + [str(value) for value in df[column].tolist()]
        longest = max(len(line) for text in texts for line in text.split("\n"))
        width = min(max(longest + 2, _MIN_COLUMN_WIDTH), _MAX_COLUMN_WIDTH)
        ws.column_dimensions[get_column_letter(index)].width = width


# --------------------------------------------------------------------------- #
# Java files and bundle
# --------------------------------------------------------------------------- #


def _validate_feature(feature_name: str) -> str:
    if not isinstance(feature_name, str) or not _FEATURE_NAME_PATTERN.fullmatch(feature_name):
        raise ValueError(
            f"feature name {feature_name!r} must be PascalCase with letters and digits only"
        )
    return feature_name


def java_file_names(feature_name: str) -> tuple[str, str]:
    """Return ('<F>Page.java', '<F>Test.java') (FR-3.3). Raises ValueError if not PascalCase."""
    feature = _validate_feature(feature_name)
    return f"{feature}Page.java", f"{feature}Test.java"


def java_bundle_name(feature_name: str) -> str:
    """Return '<F>Automation.zip' (FR-3.4). Raises ValueError if not PascalCase."""
    return f"{_validate_feature(feature_name)}Automation.zip"


def java_file_bytes(source: str) -> bytes:
    """UTF-8 bytes for one Java file, with a trailing newline and no BOM."""
    if not isinstance(source, str) or not source.strip():
        raise ValueError("Java source is empty")
    text = source if source.endswith("\n") else source + "\n"
    return text.encode("utf-8")


def java_files(
    feature_name: str, page_class_code: str, test_class_code: str
) -> list[tuple[str, bytes]]:
    """Return [(page_file_name, page_bytes), (test_file_name, test_bytes)] (FR-3.4)."""
    page_name, test_name = java_file_names(feature_name)
    return [
        (page_name, java_file_bytes(page_class_code)),
        (test_name, java_file_bytes(test_class_code)),
    ]


def build_java_bundle(
    feature_name: str, page_class_code: str, test_class_code: str
) -> tuple[str, bytes]:
    """Return ('<F>Automation.zip', zip_bytes) with the two .java files at the archive root (AC-08)."""
    archive_name = java_bundle_name(feature_name)
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, mode="w", compression=zipfile.ZIP_DEFLATED) as archive:
        for file_name, data in java_files(feature_name, page_class_code, test_class_code):
            archive.writestr(file_name, data)
    return archive_name, buffer.getvalue()
