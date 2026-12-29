"""Check local Android debug-build reports; not a runtime or release attestation."""
from pathlib import Path
import argparse
import hashlib
import json
import sys
import xml.etree.ElementTree as ET

REQUIRED = {
    "com.goreecloud.mobilecommander.AgentLifecycleTest": 1,
    "com.goreecloud.mobilecommander.AgentReadinessTest": 8,
    "com.goreecloud.mobilecommander.AgentServiceBoundaryTest": 1,
    "com.goreecloud.mobilecommander.GuidanceProgressTest": 6,
    "com.goreecloud.mobilecommander.LocalCapacityTest": 4,
    "com.goreecloud.mobilecommander.LocalConsentSessionTest": 14,
    "com.goreecloud.mobilecommander.LocalFileAccessTest": 7,
    "com.goreecloud.mobilecommander.MainActivityFlowTest": 216,
    "com.goreecloud.mobilecommander.ProblemReportTest": 5,
    "com.goreecloud.mobilecommander.RemoteAgentTest": 16,
    "com.goreecloud.mobilecommander.ChangeRequestTest": 9,
    "com.goreecloud.mobilecommander.MergeRequestTest": 9,
    "com.goreecloud.mobilecommander.CommandRequestTest": 5,
    "com.goreecloud.mobilecommander.WebRequestTest": 5,
}


def require_fresh(path: Path, not_before_ns: int | None) -> None:
    if not path.is_file():
        raise ValueError(f"missing build output: {path.name}")
    if not_before_ns is not None and path.stat().st_mtime_ns < not_before_ns:
        raise ValueError(f"stale build output: {path.name}")


def verify(build: Path, not_before_ns: int | None = None) -> dict:
    reports = build / "test-results/testDebugUnitTest"
    suites = {}
    for path in sorted(reports.glob("TEST-*.xml")):
        require_fresh(path, not_before_ns)
        root = ET.parse(path).getroot()
        name = root.attrib["name"]
        if root.tag != "testsuite" or not name or name in suites:
            raise ValueError("invalid or duplicate test suite")
        count = int(root.attrib["tests"])
        cases = root.findall("testcase")
        if count < 1 or count != len(cases):
            raise ValueError(f"{name}: missing test cases")
        identities = [(case.get("classname"), case.get("name")) for case in cases]
        if (any(cls != name or not method or not method.strip()
                for cls, method in identities) or len(set(identities)) != count):
            raise ValueError(f"{name}: missing, foreign or duplicate test identities")
        if any(int(root.attrib[key]) != 0 for key in ("errors", "failures", "skipped")):
            raise ValueError(f"{name}: failed or skipped tests")
        if any(case.find(tag) is not None for case in cases
               for tag in ("error", "failure", "skipped")):
            raise ValueError(f"{name}: failed or skipped test case")
        suites[name] = count
    for name, minimum in REQUIRED.items():
        if suites.get(name, 0) < minimum:
            raise ValueError(f"{name}: regression suite missing or reduced")
    lint_path = build / "reports/lint-results-debug.xml"
    require_fresh(lint_path, not_before_ns)
    lint = ET.parse(lint_path).getroot()
    if lint.tag != "issues" or lint.findall(".//issue"):
        raise ValueError("lint findings or invalid lint report")
    apk = build / "outputs/apk/debug/app-debug.apk"
    require_fresh(apk, not_before_ns)
    if apk.stat().st_size == 0:
        raise ValueError("debug APK missing or empty")
    with apk.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").hexdigest()
    return {"android_unit_tests": sum(suites.values()), "suites": suites,
            "lint_findings": 0, "apk_sha256": digest, "apk_bytes": apk.stat().st_size}


if __name__ == "__main__":
    try:
        parser = argparse.ArgumentParser(description=__doc__)
        parser.add_argument("--not-before-ns", type=int,
                            help="reject outputs older than the build start (epoch nanoseconds)")
        args = parser.parse_args()
        if args.not_before_ns is not None and args.not_before_ns <= 0:
            raise ValueError("build start must be positive")
        print(json.dumps(verify(Path(__file__).resolve().parents[1] / "app/build",
                                args.not_before_ns), sort_keys=True, indent=2))
    except (OSError, KeyError, ValueError, ET.ParseError) as exc:
        sys.exit(f"Android report verification failed: {exc}")
