"""Disposable report fixtures for the strict local verification gate."""
from pathlib import Path
import tempfile
import unittest
import xml.etree.ElementTree as ET

from verify_android_reports import REQUIRED, verify


class ReportVerificationTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.build = Path(self.temp.name)
        self.reports = self.build / "test-results/testDebugUnitTest"
        self.reports.mkdir(parents=True)
        self.lint = self.build / "reports/lint-results-debug.xml"
        self.lint.parent.mkdir()
        self.lint.write_text("<issues/>")
        self.apk = self.build / "outputs/apk/debug/app-debug.apk"
        self.apk.parent.mkdir(parents=True)
        self.apk.write_bytes(b"synthetic artifact")
        for name, count in REQUIRED.items():
            root = ET.Element("testsuite", name=name, tests=str(count),
                              errors="0", failures="0", skipped="0")
            for index in range(count):
                ET.SubElement(root, "testcase", name=str(index))
            ET.ElementTree(root).write(self.reports / f"TEST-{name}.xml")

    def test_valid_reports(self):
        self.assertEqual(27, verify(self.build)["android_unit_tests"])

    def test_missing_suite(self):
        next(self.reports.glob("TEST-*.xml")).unlink()
        with self.assertRaises(ValueError):
            verify(self.build)

    def test_skipped_case_even_with_zero_summary(self):
        path = next(self.reports.glob("TEST-*.xml"))
        tree = ET.parse(path)
        ET.SubElement(tree.getroot().find("testcase"), "skipped")
        tree.write(path)
        with self.assertRaises(ValueError):
            verify(self.build)

    def test_incomplete_suite(self):
        path = next(self.reports.glob("TEST-*.xml"))
        tree = ET.parse(path)
        tree.getroot().remove(tree.getroot().find("testcase"))
        tree.write(path)
        with self.assertRaises(ValueError):
            verify(self.build)

    def test_lint_warning(self):
        self.lint.write_text('<issues><issue severity="Warning"/></issues>')
        with self.assertRaises(ValueError):
            verify(self.build)

    def test_empty_apk(self):
        self.apk.write_bytes(b"")
        with self.assertRaises(ValueError):
            verify(self.build)

    def test_duplicate_suite(self):
        path = next(self.reports.glob("TEST-*.xml"))
        (self.reports / "TEST-duplicate.xml").write_bytes(path.read_bytes())
        with self.assertRaises(ValueError):
            verify(self.build)


if __name__ == "__main__":
    unittest.main()
