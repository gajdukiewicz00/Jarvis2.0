#!/usr/bin/env python3
"""Summarize generated XML only; fail if scoped integration tests were skipped."""
import argparse
import json
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]


def test_counts(paths):
    result = dict(tests=0, failures=0, errors=0, skipped=0)
    for path in paths:
        root = ET.parse(path).getroot()
        suites = [root] if root.tag == "testsuite" else root.findall("testsuite")
        for suite in suites:
            for key in result:
                result[key] += int(suite.get(key, 0))
    result["passed"] = result["tests"] - result["failures"] - result["errors"] - result["skipped"]
    return result


def java_coverage(path):
    root = ET.parse(path).getroot()
    counters = {}
    for counter in root.findall("counter"):
        covered, missed = int(counter.get("covered")), int(counter.get("missed"))
        counters[counter.get("type").lower()] = {"covered": covered, "missed": missed,
                "percent": 100 * covered / (covered + missed) if covered + missed else None}
    return counters


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    module = ROOT / "apps/memory-service/target"
    result = {"java_memory_unit": test_counts((module / "surefire-reports").glob("TEST-*.xml")),
        "java_diploma_unit": test_counts((module / "surefire-reports").glob("TEST-org.jarvis.memory.hcr.*.xml")),
        "java_diploma_integration": test_counts((module / "failsafe-reports").glob("TEST-org.jarvis.memory.hcr.*.xml")),
        "java_memory_integration_all": test_counts((module / "failsafe-reports").glob("TEST-*.xml")),
        "python": test_counts([ROOT / "target/stage3/python-tests.xml"]),
        "java_diploma_coverage": java_coverage(module / "site/jacoco-stage3/jacoco.xml"),
        "java_memory_module_coverage": java_coverage(module / "site/jacoco/jacoco.xml")}
    python = ET.parse(ROOT / "target/stage3/python-coverage.xml").getroot()
    covered, total = int(python.get("lines-covered")), int(python.get("lines-valid"))
    result["python_diploma_coverage"] = {"covered": covered, "total": total, "percent": covered / total * 100}
    if args.check:
        for name in ("java_memory_unit", "java_diploma_unit", "java_diploma_integration", "java_memory_integration_all", "python"):
            tests = result[name]
            assert tests["tests"] > 0 and not any(tests[k] for k in ("failures", "errors", "skipped")), (name, tests)
        assert result["java_diploma_coverage"]["line"]["percent"] >= 70
        assert result["python_diploma_coverage"]["percent"] >= 70
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, indent=2) + "\n")
    print(json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
