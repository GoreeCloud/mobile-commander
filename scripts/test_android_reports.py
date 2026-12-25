"""Disposable report fixtures for the strict local verification gate."""
from pathlib import Path
import os
import tempfile
import time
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
                ET.SubElement(root, "testcase", name=str(index), classname=name)
            ET.ElementTree(root).write(self.reports / f"TEST-{name}.xml")

    def test_valid_reports(self):
        self.assertEqual(273, verify(self.build)["android_unit_tests"])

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

    def test_duplicate_case_identity(self):
        path = next(self.reports.glob("TEST-*.xml"))
        tree = ET.parse(path)
        cases = tree.getroot().findall("testcase")
        cases[1].set("name", cases[0].get("name"))
        tree.write(path)
        with self.assertRaisesRegex(ValueError, "duplicate test identities"):
            verify(self.build)

    def test_foreign_class(self):
        path = next(self.reports.glob("TEST-*.xml"))
        tree = ET.parse(path)
        tree.getroot().find("testcase").set("classname", "foreign")
        tree.write(path)
        with self.assertRaisesRegex(ValueError, "foreign"):
            verify(self.build)

    def test_missing_case_identity(self):
        path = next(self.reports.glob("TEST-*.xml"))
        tree = ET.parse(path)
        del tree.getroot().find("testcase").attrib["name"]
        tree.write(path)
        with self.assertRaisesRegex(ValueError, "missing"):
            verify(self.build)

    def test_freshness_for_all_outputs(self):
        start = time.time_ns() - 1_000_000_000
        paths = [*self.reports.glob("TEST-*.xml"), self.lint, self.apk]
        for path in paths:
            os.utime(path, ns=(start, start))
        self.assertEqual(273, verify(self.build, start)["android_unit_tests"])
        for path in paths:
            with self.subTest(path=path.name):
                os.utime(path, ns=(start - 1, start - 1))
                with self.assertRaisesRegex(ValueError, "stale build output"):
                    verify(self.build, start)
                os.utime(path, ns=(start, start))


if __name__ == "__main__":
    unittest.main()
