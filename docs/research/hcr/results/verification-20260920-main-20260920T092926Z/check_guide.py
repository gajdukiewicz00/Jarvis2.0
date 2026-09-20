"""Execute the actual Bash blocks from demo-guide and retain terminal evidence.

Run only after the runtime agent has handed over database/model ownership.
No experimental ranking/evaluation functions are imported.
"""
import datetime
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import textwrap
import time

ROOT = Path(__file__).resolve().parents[5]
HERE = Path(__file__).resolve().parent
GUIDE = ROOT / "docs/research/hcr/demo-guide.md"


def read(path):
    return json.loads(path.read_text())


def save(path, data):
    with path.open("x") as output:
        json.dump(data, output, ensure_ascii=False, indent=2)
        output.write("\n")


def equal_numbers(left, right):
    if isinstance(left, dict):
        assert left.keys() == right.keys()
        for key in left:
            equal_numbers(left[key], right[key])
    elif isinstance(left, list):
        assert len(left) == len(right)
        for a, b in zip(left, right):
            equal_numbers(a, b)
    elif isinstance(left, float):
        assert abs(left - right) <= 1e-12, (left, right)
    else:
        assert left == right, (left, right)


def main():
    mode = sys.argv[1]
    selectors = {
        "start-db": "HCR_IMAGE=",
        "short-demo": "HCR_DEMO_ID=",
        "environment": "from huggingface_hub import snapshot_download",
        "offline": "HCR_OFFLINE_DIR=",
        "q13": '--run "$HCR_DEMO_DIR/replay" --query q13',
        "stop-existing-noop": 'if [ "${HCR_CREATED_CONTAINER:-}"',
        "fresh-presentation": 'python3 scripts/hcr/present.py example \\\n  --prepared "$HCR_FULL_DIR/prepared"',
    }
    blocks = [textwrap.dedent(match) for match in re.findall(
        r"^[ \t]*```bash\n(.*?)^[ \t]*```", GUIDE.read_text(), re.M | re.S)]
    matches = [block for block in blocks if selectors[mode] in block]
    assert len(matches) == 1, (mode, len(matches))
    block = matches[0]
    out = HERE / mode
    out.mkdir()
    script = out / (mode + ".sh")
    script.write_text(block)
    environment = os.environ.copy()
    added_environment = {}
    if mode == "fresh-presentation":
        runtime = HERE.parent / "verification-20260920-runtime"
        artifacts = out / "artifacts"
        artifacts.mkdir()
        shutil.copytree(runtime / "fresh-prepared", artifacts / "prepared")
        shutil.copytree(runtime / "fresh-run", artifacts / "run")
        added_environment["HCR_FULL_DIR"] = str(artifacts)
    elif mode == "q13":
        added_environment["HCR_DEMO_DIR"] = read(
            HERE / "short-demo/validation.json")["temporary_directory"]
    environment.update(added_environment)
    subprocess.run(["bash", "-n", str(script)], check=True)
    started = datetime.datetime.now(datetime.timezone.utc).isoformat()
    begin = time.perf_counter()
    result = subprocess.run(["bash", str(script)], cwd=ROOT, text=True, env=environment,
                            stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    (out / "stdout.txt").write_text(result.stdout)
    (out / "stderr.txt").write_text(result.stderr)
    save(out / "command.json", {
        "argv": ["bash", str(script)], "cwd": str(ROOT),
        "started_at": started, "elapsed_seconds": time.perf_counter() - begin,
        "exit_code": result.returncode,
        "script_sha256": hashlib.sha256(script.read_bytes()).hexdigest(),
        "extracted_verbatim_from": str(GUIDE),
        "environment_overrides": added_environment,
    })
    print(json.dumps({"step": mode, "exit_code": result.returncode,
                      "evidence": str(out)}, ensure_ascii=False), flush=True)
    if result.returncode:
        print(result.stdout[-4000:])
        print(result.stderr[-4000:])
        raise SystemExit(result.returncode)
    original = ROOT / "docs/research/hcr/results/run-v2"
    if mode == "short-demo":
        temporary = Path(re.search(r"^Результаты: (.+)$", result.stdout, re.M)[1])
        shutil.copytree(temporary, out / "artifacts")
        baseline = read(original / "rankings.json")
        repeated = read(temporary / "replay/rankings.json")
        assert len(baseline) == len(repeated) == 45
        for before, after in zip(baseline, repeated):
            assert {k: v for k, v in before.items() if k != "elapsed_ms"} == {
                k: v for k, v in after.items() if k != "elapsed_ms"}
        assert read(original / "metrics.json") == read(temporary / "replay/metrics.json")
        run = read(temporary / "replay/run.json")
        assert run["status"] == "technically_valid"
        for name, expected in run["outputs"].items():
            assert hashlib.sha256((temporary / "replay" / name).read_bytes()).hexdigest() == expected
        save(out / "validation.json", {
            "status": "passed", "temporary_directory": str(temporary),
            "schema": run["schema"], "rankings": 45,
            "all_fields_except_elapsed_ms_exactly_equal": True,
            "metrics_exactly_equal": True, "output_hashes_valid": True,
            "errors": sum(bool(row["error"]) for row in repeated),
        })
    elif mode == "offline":
        temporary = Path(re.search(r"^Новый offline-пересчёт: (.+)$", result.stdout, re.M)[1])
        equal_numbers(read(original / "metrics.json"), read(temporary))
        shutil.copy2(temporary, out / "metrics.json")
        save(out / "validation.json", {"status": "passed", "tolerance": 1e-12,
                                        "metrics_match": True, "model_or_db_calls": False})


if __name__ == "__main__":
    main()
