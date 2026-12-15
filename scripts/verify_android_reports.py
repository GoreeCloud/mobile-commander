"""Check local Android debug-build reports; not a runtime or release attestation."""
from pathlib import Path
import hashlib
import json
import sys
import xml.etree.ElementTree as ET

REQUIRED = {
    "com.goreecloud.mobilecommander.GuidanceProgressTest": 6,
    "com.goreecloud.mobilecommander.LocalConsentSessionTest": 14,
    "com.goreecloud.mobilecommander.LocalFileAccessTest": 7,
}


def verify(build: Path) -> dict:
    reports = build / "test-results/testDebugUnitTest"
    suites = {}
    for path in sorted(reports.glob("TEST-*.xml")):
        root = ET.parse(path).getroot()
        name = root.attrib["name"]
        if root.tag != "testsuite" or not name or name in suites:
            raise ValueError("invalid or duplicate test suite")
        count = int(root.attrib["tests"])
        cases = root.findall("testcase")
        if count < 1 or count != len(cases):
            raise ValueError(f"{name}: missing test cases")
        if any(int(root.attrib[key]) != 0 for key in ("errors", "failures", "skipped")):
            raise ValueError(f"{name}: failed or skipped tests")
        if any(case.find(tag) is not None for case in cases
               for tag in ("error", "failure", "skipped")):
            raise ValueError(f"{name}: failed or skipped test case")
        suites[name] = count
    for name, minimum in REQUIRED.items():
        if suites.get(name, 0) < minimum:
            raise ValueError(f"{name}: regression suite missing or reduced")
    lint = ET.parse(build / "reports/lint-results-debug.xml").getroot()
    if lint.tag != "issues" or lint.findall(".//issue"):
        raise ValueError("lint findings or invalid lint report")
    apk = build / "outputs/apk/debug/app-debug.apk"
    if not apk.is_file() or apk.stat().st_size == 0:
        raise ValueError("debug APK missing or empty")
    with apk.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").hexdigest()
    return {"android_unit_tests": sum(suites.values()), "suites": suites,
            "lint_findings": 0, "apk_sha256": digest, "apk_bytes": apk.stat().st_size}


if __name__ == "__main__":
    try:
        if len(sys.argv) != 1:
            raise ValueError("run without arguments from the repository checkout")
        print(json.dumps(verify(Path(__file__).resolve().parents[1] / "app/build"),
                         sort_keys=True, indent=2))
    except (OSError, KeyError, ValueError, ET.ParseError) as exc:
        sys.exit(f"Android report verification failed: {exc}")
