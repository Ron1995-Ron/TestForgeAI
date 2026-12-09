"""T004 checks for utils/exporter.py. Offline: no network, no API key."""

import csv
import io
import unittest
import zipfile

import openpyxl
import pandas as pd

from utils import exporter as ex

CASES = [
    {"test_id": "TC-001", "category": "Positive", "title": "Valid login",
     "preconditions": "Account exists", "steps": ["Open page", "Sign in"],
     "expected_result": "Dashboard shown"},
    {"test_id": "TC-002", "category": "Negative", "title": "Café — naïve input",
     "preconditions": "None", "steps": ["Enter 'José' in name", "Submit"],
     "expected_result": "Error: invalid name"},
    {"test_id": "TC-003", "category": "Boundary", "title": "=SUM(1,1) injected title",
     "preconditions": "None", "steps": ["Enter 8 characters"],
     "expected_result": "Accepted"},
]

PAGE_SRC = "package com.testforge.automation;\n\npublic class LoginPage {}"
TEST_SRC = "package com.testforge.automation;\n\npublic class LoginTest {}"


def _df():
    return ex.manual_cases_to_dataframe(CASES)


class StepsAndDataFrameTests(unittest.TestCase):
    def test_steps_numbered_one_per_line(self):
        self.assertEqual(ex.steps_to_cell(["Open page", "Sign in"]),
                         "1. Open page\n2. Sign in")

    def test_steps_empty_list_gives_empty_string(self):
        self.assertEqual(ex.steps_to_cell([]), "")

    def test_columns_are_display_names_in_order(self):  # AC-03
        df = _df()
        self.assertEqual(list(df.columns), list(ex.MANUAL_TEST_COLUMNS))
        self.assertEqual(list(ex.MANUAL_TEST_COLUMNS),
                         ["Test ID", "Category", "Title", "Preconditions", "Steps",
                          "Expected Result"])

    def test_one_row_per_case_with_mapped_values(self):
        df = _df()
        self.assertEqual(len(df), 3)
        self.assertEqual(df.iloc[0]["Test ID"], "TC-001")
        self.assertEqual(df.iloc[0]["Expected Result"], "Dashboard shown")
        self.assertEqual(df.iloc[0]["Steps"], "1. Open page\n2. Sign in")

    def test_empty_case_list_gives_header_only_frame(self):
        df = ex.manual_cases_to_dataframe([])
        self.assertEqual(list(df.columns), list(ex.MANUAL_TEST_COLUMNS))
        self.assertEqual(len(df), 0)

    def test_missing_key_raises_value_error(self):
        bad = [dict(CASES[0])]
        del bad[0]["title"]
        with self.assertRaises(ValueError) as ctx:
            ex.manual_cases_to_dataframe(bad)
        self.assertIn("title", str(ctx.exception))


class CsvTests(unittest.TestCase):
    def test_bytes_start_with_utf8_bom(self):  # AC-04
        data = ex.dataframe_to_csv_bytes(_df())
        self.assertTrue(data.startswith(b"\xef\xbb\xbf"))

    def test_decodes_with_utf8_sig_and_keeps_special_characters(self):  # AC-04
        text = ex.dataframe_to_csv_bytes(_df()).decode("utf-8-sig")
        self.assertIn("Café — naïve input", text)
        self.assertNotIn("Ã", text)  # no mojibake

    def test_round_trip_header_and_rows(self):
        text = ex.dataframe_to_csv_bytes(_df()).decode("utf-8-sig")
        rows = list(csv.reader(io.StringIO(text, newline="")))
        self.assertEqual(rows[0], list(ex.MANUAL_TEST_COLUMNS))
        self.assertEqual(len(rows), 4)  # header + 3 cases
        self.assertEqual(rows[1][4], "1. Open page\n2. Sign in")  # multi-line cell kept

    def test_uses_crlf_line_endings(self):
        text = ex.dataframe_to_csv_bytes(_df()).decode("utf-8-sig")
        self.assertIn("\r\n", text)

    def test_no_index_column(self):
        text = ex.dataframe_to_csv_bytes(_df()).decode("utf-8-sig")
        header = next(csv.reader(io.StringIO(text, newline="")))
        self.assertEqual(len(header), len(ex.MANUAL_TEST_COLUMNS))

    def test_formula_like_cell_is_neutralised(self):
        text = ex.dataframe_to_csv_bytes(_df()).decode("utf-8-sig")
        rows = list(csv.reader(io.StringIO(text, newline="")))
        self.assertEqual(rows[3][2], "'=SUM(1,1) injected title")

    def test_ui_dataframe_not_modified_by_export(self):
        df = _df()
        ex.dataframe_to_csv_bytes(df)
        self.assertEqual(df.iloc[2]["Title"], "=SUM(1,1) injected title")

    def test_empty_frame_still_writes_header_with_bom(self):
        data = ex.dataframe_to_csv_bytes(ex.manual_cases_to_dataframe([]))
        self.assertTrue(data.startswith(b"\xef\xbb\xbf"))
        self.assertIn(b"Test ID", data)


class XlsxTests(unittest.TestCase):
    def _load(self):
        return openpyxl.load_workbook(io.BytesIO(ex.dataframe_to_xlsx_bytes(_df())))

    def test_single_sheet_named_test_cases(self):  # AC-05
        wb = self._load()
        self.assertEqual(wb.sheetnames, ["Test Cases"])

    def test_header_row_matches_columns(self):  # AC-05
        ws = self._load()["Test Cases"]
        header = [cell.value for cell in ws[1]]
        self.assertEqual(header, list(ex.MANUAL_TEST_COLUMNS))

    def test_one_row_per_case(self):  # AC-05
        ws = self._load()["Test Cases"]
        self.assertEqual(ws.max_row, 1 + len(CASES))
        self.assertEqual(ws.cell(row=2, column=1).value, "TC-001")

    def test_special_characters_survive(self):
        ws = self._load()["Test Cases"]
        self.assertEqual(ws.cell(row=3, column=3).value, "Café — naïve input")

    def test_header_is_bold_and_frozen(self):
        ws = self._load()["Test Cases"]
        for cell in ws[1]:
            self.assertTrue(cell.font.bold, cell.value)
        self.assertEqual(ws.freeze_panes, "A2")

    def test_column_widths_fitted(self):
        ws = self._load()["Test Cases"]
        for letter in "ABCDEF":
            width = ws.column_dimensions[letter].width
            self.assertGreaterEqual(width, ex._MIN_COLUMN_WIDTH)
            self.assertLessEqual(width, ex._MAX_COLUMN_WIDTH)
        # The Title column holds the longest text, so it should be wider than Test ID.
        self.assertGreater(ws.column_dimensions["C"].width,
                           ws.column_dimensions["A"].width)

    def test_steps_cell_wraps(self):
        ws = self._load()["Test Cases"]
        self.assertTrue(ws.cell(row=2, column=5).alignment.wrap_text)

    def test_formula_like_cell_stored_as_text_not_formula(self):  # export safety
        ws = self._load()["Test Cases"]
        cell = ws.cell(row=4, column=3)
        self.assertEqual(cell.value, "'=SUM(1,1) injected title")
        self.assertNotEqual(cell.data_type, "f")

    def test_empty_frame_still_has_header(self):
        wb = openpyxl.load_workbook(io.BytesIO(
            ex.dataframe_to_xlsx_bytes(ex.manual_cases_to_dataframe([]))))
        self.assertEqual([c.value for c in wb["Test Cases"][1]], list(ex.MANUAL_TEST_COLUMNS))


class JavaFileNameTests(unittest.TestCase):
    def test_names(self):  # FR-3.3
        self.assertEqual(ex.java_file_names("Login"), ("LoginPage.java", "LoginTest.java"))

    def test_bundle_name(self):  # FR-3.4
        self.assertEqual(ex.java_bundle_name("Login"), "LoginAutomation.zip")

    def test_digits_allowed(self):
        self.assertEqual(ex.java_file_names("Login2FA")[0], "Login2FAPage.java")

    def test_non_pascal_rejected(self):
        for bad in ["login", "User Login", "Login-Form", "", "Login.java"]:
            with self.subTest(name=bad):
                with self.assertRaises(ValueError):
                    ex.java_file_names(bad)
                with self.assertRaises(ValueError):
                    ex.java_bundle_name(bad)

    def test_non_string_rejected(self):
        with self.assertRaises(ValueError):
            ex.java_file_names(None)


class JavaBytesTests(unittest.TestCase):
    def test_bytes_utf8_with_trailing_newline_no_bom(self):
        data = ex.java_file_bytes(PAGE_SRC)
        self.assertEqual(data, (PAGE_SRC + "\n").encode("utf-8"))
        self.assertFalse(data.startswith(b"\xef\xbb\xbf"))

    def test_existing_trailing_newline_not_doubled(self):
        self.assertEqual(ex.java_file_bytes(PAGE_SRC + "\n"), (PAGE_SRC + "\n").encode())

    def test_blank_source_rejected(self):
        with self.assertRaises(ValueError):
            ex.java_file_bytes("   ")

    def test_java_files_returns_names_and_bytes_in_order(self):  # FR-3.4
        files = ex.java_files("Login", PAGE_SRC, TEST_SRC)
        self.assertEqual([name for name, _ in files], ["LoginPage.java", "LoginTest.java"])
        self.assertEqual(files[0][1], ex.java_file_bytes(PAGE_SRC))
        self.assertEqual(files[1][1], ex.java_file_bytes(TEST_SRC))


class ZipBundleTests(unittest.TestCase):
    def setUp(self):
        self.name, self.data = ex.build_java_bundle("Login", PAGE_SRC, TEST_SRC)
        self.archive = zipfile.ZipFile(io.BytesIO(self.data))

    def tearDown(self):
        self.archive.close()

    def test_bundle_name(self):  # FR-3.4
        self.assertEqual(self.name, "LoginAutomation.zip")

    def test_is_valid_zip(self):
        self.assertTrue(zipfile.is_zipfile(io.BytesIO(self.data)))
        self.assertIsNone(self.archive.testzip())

    def test_contains_exactly_two_root_entries(self):  # AC-08
        self.assertEqual(sorted(self.archive.namelist()),
                         ["LoginPage.java", "LoginTest.java"])

    def test_entry_contents_match_inputs(self):  # AC-08
        self.assertEqual(self.archive.read("LoginPage.java"), ex.java_file_bytes(PAGE_SRC))
        self.assertEqual(self.archive.read("LoginTest.java"), ex.java_file_bytes(TEST_SRC))

    def test_matches_individual_downloads(self):  # AC-08
        individual = dict(ex.java_files("Login", PAGE_SRC, TEST_SRC))
        for name in self.archive.namelist():
            self.assertEqual(self.archive.read(name), individual[name])

    def test_invalid_feature_rejected_before_zipping(self):
        with self.assertRaises(ValueError):
            ex.build_java_bundle("login", PAGE_SRC, TEST_SRC)

    def test_package_line_carried_through(self):  # AC-15
        text = self.archive.read("LoginPage.java").decode("utf-8")
        self.assertIn("package com.testforge.automation;", text)


if __name__ == "__main__":
    unittest.main()
