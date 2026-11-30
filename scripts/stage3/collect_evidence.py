#!/usr/bin/env python3
"""Preserve generated reports, removing runtime properties and ephemeral test passwords.

Testcase names, outcomes, counters and coverage are copied unchanged. Full original
Maven reports remain under target/. No environment file or JWT is collected.
"""
import argparse
import json
from pathlib import Path
import re
import shutil
import xml.etree.ElementTree as ET
from summarize import ROOT, java_coverage, test_counts


def clean_text(text):
    text = re.sub(r"Using generated security password: [^\s<]+", "Using generated security password: [REDACTED ephemeral test password]", text)
    return text


def copy_junit(source, destination):
    destination.mkdir(parents=True, exist_ok=True)
    for file in source.glob("TEST-*.xml"):
        root = ET.parse(file).getroot()
        for properties in root.findall("properties"):
            root.remove(properties)
        for node in root.iter():
            if node.text:
                node.text = clean_text(node.text)
        ET.ElementTree(root).write(destination / file.name, encoding="utf-8", xml_declaration=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--reactor-log", type=Path)
    args = parser.parse_args()
    destination = ROOT / "submission/stage3"
    module = ROOT / "apps/memory-service/target"
    for source, name in [(module / "site/jacoco-stage3", "java"), (ROOT / "target/stage3/python-coverage", "python")]:
        shutil.copytree(source, destination / "COVERAGE_REPORT" / name, dirs_exist_ok=True)
    shutil.copy2(ROOT / "target/stage3/python-coverage.xml", destination / "COVERAGE_REPORT/python/coverage.xml")
    copy_junit(module / "surefire-reports", destination / "TEST_RESULTS/java-unit")
    copy_junit(module / "failsafe-reports", destination / "TEST_RESULTS/java-integration")
    shutil.copy2(ROOT / "target/stage3/python-tests.xml", destination / "TEST_RESULTS/python-tests.xml")
    if args.reactor_log:
        reports = sorted(ROOT.glob("apps/*/target/site/jacoco/jacoco.xml")) + sorted(ROOT.glob("libs/*/target/site/jacoco/jacoco.xml"))
        assert len(reports) == 23, f"Expected all 23 Maven module reports, found {len(reports)}"
        per_module = {str(p.parents[3].relative_to(ROOT)): java_coverage(p) for p in reports}
        covered = sum(v["line"]["covered"] for v in per_module.values())
        missed = sum(v["line"]["missed"] for v in per_module.values())
        units = sorted(ROOT.glob("apps/*/target/surefire-reports/TEST-*.xml")) + sorted(ROOT.glob("libs/*/target/surefire-reports/TEST-*.xml"))
        failures = []
        for path in units:
            for test in ET.parse(path).getroot().findall("testcase"):
                for kind in ("failure", "error"):
                    problem = test.find(kind)
                    if problem is not None:
                        failures.append({"class": test.get("classname"), "test": test.get("name"), "kind": kind, "message": problem.get("message")})
        summary = {"scope": "All 23 Maven modules (Java and JVM Kotlin); excludes Python services, Android/Gradle and non-JVM files. Not a whole multilingual repository percentage.",
            "coverage_note": "Latest module XML after the clean reactor and scoped Stage3 rechecks; JaCoCo counters are summed, not percentages averaged.",
            "command": "mvn -B -ntp -fae clean verify -Pstage3", "unit_tests": test_counts(units), "failures": failures,
            "coverage": {"covered_lines": covered, "missed_lines": missed, "percent": covered / (covered + missed) * 100},
            "per_module": per_module}
        (destination / "TEST_RESULTS/reactor-summary.json").write_text(json.dumps(summary, indent=2) + "\n")
        lines = args.reactor_log.read_text().splitlines()
        # Preserve Maven outcomes, not unrelated application logs or potential local dataset details.
        keep = [line for line in lines if line.startswith(("[INFO] Tests run:", "[ERROR] Tests run:",
                "[INFO] Reactor Summary", "[INFO] BUILD ", "[INFO] Total time:", "[INFO] Finished at:",
                "[ERROR] Failed to execute", "[ERROR]   ")) or re.match(r"\[INFO\].*\.{4,} (SUCCESS|FAILURE|SKIPPED)", line)]
        (destination / "TEST_RESULTS/full-reactor.txt").write_text(
            "Maven outcomes extracted from the actual clean verification log; application logs omitted.\n"
            + "Command: mvn -B -ntp -fae clean verify -Pstage3\n" + clean_text("\n".join(keep)) + "\n")
        for file in reports:
            relative = file.parents[3].relative_to(ROOT)
            target = destination / "COVERAGE_REPORT/reactor" / relative
            target.mkdir(parents=True, exist_ok=True)
            shutil.copy2(file, target / "jacoco.xml")
    for path in (destination / "TEST_RESULTS").glob("*.txt"):
        path.write_text(clean_text(path.read_text()))
    print("Preserved generated reports; removed JUnit system properties and ephemeral generated passwords only")


if __name__ == "__main__":
    main()
