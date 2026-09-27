"""Independently audit saved HCR metrics without database/model/project imports.

Uses exact fractions; accepts float rounding within 1e-12. This verifies saved
rankings and their reports, not a new retrieval or a new quality experiment.
Run from any directory. Optional --output exclusively creates a new JSON file.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import math
from fractions import Fraction
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
RESULTS = ROOT / "docs/research/hcr/results"
MODES = ("semantic", "classification", "hybrid")
KS = (1, 3, 5)
TOLERANCE = 1e-12
RUNS = {
    "main": "run-v2",
    "replay_v2": "replay-v2",
    "cached_19": "verification-20260919/runtime/cached-replay",
    "fresh_19": "verification-20260919/runtime/fresh-run",
    "cached_20": "verification-20260920-runtime/cached-replay",
    "fresh_20": "verification-20260920-runtime/fresh-run",
    "demo_19": "verification-20260919/short-demo/artifacts/replay",
    "demo_20": "verification-20260920-main-20260920T092926Z/short-demo/artifacts/replay",
    "editorial_demo_20": "editorial-20260920/integration/short-demo/replay",
}
PREPARED = {
    "main": "prepared-v2",
    "fresh_19": "verification-20260919/runtime/fresh-prepared",
    "fresh_20": "verification-20260920-runtime/fresh-prepared",
}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def read(path):
    return json.loads(path.read_text(encoding="utf-8"))


def compute(gold, ids):
    result = {}
    for k in KS:
        positions = [i for i, item in enumerate(ids[:k], 1) if item in gold]
        result[str(k)] = {
            "hit": Fraction(bool(positions)),
            "recall": Fraction(len(positions), len(gold)),
            "mrr": Fraction(1, positions[0]) if positions else Fraction(0),
        }
    return result


def average(rows):
    return {str(k): {metric: sum(row[str(k)][metric] for row in rows) / len(rows)
                     for metric in ("hit", "recall", "mrr")} for k in KS}


def check_metrics(actual, saved):
    count = 0
    for k, metrics in actual.items():
        for name, value in metrics.items():
            found = saved[k][name]
            require(isinstance(found, (int, float)) and not isinstance(found, bool)
                    and math.isfinite(found) and abs(float(value) - found) <= TOLERANCE,
                    f"Metric mismatch {name}@{k}: {found} != {value}")
            count += 1
    return count


def json_numbers(value):
    if isinstance(value, Fraction):
        return float(value)
    if isinstance(value, dict):
        return {key: json_numbers(item) for key, item in value.items()}
    if isinstance(value, list):
        return [json_numbers(item) for item in value]
    return value


def audit_run(directory, benchmark):
    runs, saved, meta = [read(directory / name) for name in
                          ("rankings.json", "metrics.json", "run.json")]
    require(saved["ks"] == list(KS), "Unexpected cutoffs")
    require(set(saved["by_mode"]) == set(MODES), "Unexpected metric modes")
    for name, expected in meta["outputs"].items():
        require(digest(directory / name) == expected, f"Output hash mismatch: {directory.name}/{name}")
    index = {(run["mode"], run["query_id"]): run for run in runs}
    queries = benchmark["queries"]
    require(len(index) == len(runs) == 45, "Expected 45 unique query/mode runs")
    require(set(index) == {(mode, q["query_id"]) for mode in MODES for q in queries},
            "Unexpected query/mode keys")
    memory_ids = {memory["memory_id"] for memory in benchmark["memories"]}
    count, report = 0, {}
    for mode in MODES:
        rows, errors = {}, {}
        saved_mode = saved["by_mode"][mode]
        per_query = {row["query_id"]: row for row in saved_mode["per_query"]}
        require(len(per_query) == len(saved_mode["per_query"]) == 15, "Unexpected per-query report")
        for query in queries:
            qid, gold = query["query_id"], set(query["relevant_memory_ids"])
            run = index[mode, qid]
            ids = [row["memory_id"] for row in run["results"]]
            require(len(ids) <= 5 and len(ids) == len(set(ids)) and set(ids) <= memory_ids, "Invalid ranking IDs/cutoff")
            require(all(type(row["rank"]) is int for row in run["results"])
                    and [row["rank"] for row in run["results"]] == list(range(1, len(ids) + 1)),
                    "Noncontiguous ranking")
            errors[qid] = run["error"]
            ids = ids if run["error"] is None else []
            rows[qid] = compute(gold, ids)
            old = per_query[qid]
            require(old["retrieved_memory_ids"] == ids and old["relevant_memory_ids"] == query["relevant_memory_ids"]
                    and old["error"] == run["error"] and old["category"] == query["category"],
                    f"Per-query metadata mismatch: {mode}/{qid}")
            count += check_metrics(rows[qid], old["metrics"])
        categories = sorted({q["category"] for q in queries})
        mode_report = {"overall": {}, "by_category": {}}
        for category in [None] + categories:
            qids = [q["query_id"] for q in queries if category is None or q["category"] == category]
            actual = average([rows[qid] for qid in qids])
            old = saved_mode["overall"] if category is None else saved_mode["by_category"][category]
            require(old["query_count"] == len(qids) and old["error_count"] == sum(errors[qid] is not None for qid in qids),
                    "Wrong query/error denominator")
            count += check_metrics(actual, old["metrics"])
            if category is None:
                mode_report["overall"] = actual
            else:
                mode_report["by_category"][category] = actual
        require(len(saved_mode["multi_memory"]) == 3
                and {row["query_id"] for row in saved_mode["multi_memory"]}
                == {q["query_id"] for q in queries if q["category"] == "multi_memory"},
                "Unexpected or duplicate multi-memory queries")
        for multi in saved_mode["multi_memory"]:
            query = next(q for q in queries if q["query_id"] == multi["query_id"])
            require(query["category"] == "multi_memory", "Unexpected multi-memory query")
            gold = set(query["relevant_memory_ids"])
            ids = per_query[query["query_id"]]["retrieved_memory_ids"]
            require(multi["relevant_count"] == len(gold), "Wrong gold count")
            for k in KS:
                require(multi["at_k"][str(k)] == {"all_retrieved": gold.issubset(ids[:k]), "feasible": len(gold) <= k},
                        "Wrong full-set/feasibility flag")
        mode_report["examples"] = {qid: {"ids": per_query[qid]["retrieved_memory_ids"], "metrics": rows[qid]}
                                   for qid in ("q05", "q10", "q13")}
        report[mode] = mode_report
    return {"path": str(directory.relative_to(ROOT)), "metric_values_checked": count,
            "error_count": sum(run["error"] is not None for run in runs),
            "rankings_sha256": digest(directory / "rankings.json"),
            "metrics_sha256": digest(directory / "metrics.json"),
            "by_mode": report}, index, meta


def audit():
    frozen, integrity = RESULTS / "frozen-v2", {}
    manifest = read(frozen / "manifest.json")
    for version in ("v1", "v2"):
        folder = RESULTS / f"frozen-{version}"
        historical = read(folder / "manifest.json")
        for name, expected in historical["frozen_files"].items():
            require(digest(folder / name) == expected, f"Frozen hash mismatch: {version}/{name}")
        integrity[f"frozen_{version}_files_checked"] = len(historical["frozen_files"])
    for name, expected in manifest["sources"].items():
        require(digest(ROOT / name) == expected, f"Frozen v2 source mismatch: {name}")
    integrity["current_v2_sources_checked"] = len(manifest["sources"])
    prompts_identical = (RESULTS / "frozen-v1/prompts.json").read_bytes() == (frozen / "prompts.json").read_bytes()
    require(prompts_identical, "Frozen prompts differ")
    v1, v2 = [read(RESULTS / f"frozen-{version}/protocol.json") for version in ("v1", "v2")]
    require("response_format" not in v1["generation"] and
            v2["generation"]["response_format"]["type"] == "json_schema", "Unexpected schema history")
    costs, prepared_hashes = {}, {}
    for label, path in PREPARED.items():
        folder = RESULTS / path
        prepared = read(folder / "prepared-manifest.json")
        require(prepared["manifest_sha256"] == digest(frozen / "manifest.json"), "Prepared freeze mismatch")
        expected_names = {f"memories/m{i:02}.json" for i in range(1, 21)} | {f"queries/q{i:02}.json" for i in range(1, 16)}
        require(set(prepared["files"]) == expected_names | {"provenance.json"}, "Incomplete prepared manifest")
        items = []
        for name, expected in prepared["files"].items():
            require(digest(folder / name) == expected, f"Prepared hash mismatch: {path}/{name}")
            if name in expected_names:
                items.append(read(folder / name))
        classifications = [item["classification"] for item in items]
        costs[label] = {
            "prepared_path": str(folder.relative_to(ROOT)), "representations": len(items),
            "semantic_memory_vectors": sum(len(item.get("embeddings", [])) for item in items),
            "semantic_query_vectors": sum("embedding" in item for item in items),
            "classification_memory_vectors": sum(len(item["classification_embeddings"]) for item in items if "memory_id" in item),
            "classification_query_vectors": sum(len(item["classification_embeddings"]) for item in items if "query_id" in item),
            "recorded_generation_calls": len(classifications),
            "generation_elapsed_ms_sum": sum(item["elapsed_ms"] for item in classifications),
            "generation_usage_sum": {key: sum(item["usage"][key] for item in classifications)
                                     for key in ("prompt", "completion", "total")},
            "timing_scope": "Sum of recorded classification-call elapsed_ms; not end-to-end latency or a performance benchmark",
        }
        prepared_hashes[label] = digest(folder / "prepared-manifest.json")
    benchmark = read(frozen / "benchmark.json")
    reports, indexes = {}, {}
    for label, path in RUNS.items():
        reports[label], indexes[label], meta = audit_run(RESULTS / path, benchmark)
        require(meta["frozen_manifest_sha256"] == digest(frozen / "manifest.json"), "Run freeze mismatch")
        prepared_label = label if label.startswith("fresh") else "main"
        require(meta["prepared_manifest_sha256"] == prepared_hashes[prepared_label], "Run prepared mismatch")
    replays = {}
    for label in sorted(RUNS.keys() - PREPARED.keys()):
        for key, original in indexes["main"].items():
            for field in ("results", "candidates", "context", "error"):
                require(original[field] == indexes[label][key][field], f"Replay mismatch: {label}/{key}/{field}")
        replays[label] = {"query_mode_rankings_equal": 45, "comparison": "results, candidates, context, error; excludes elapsed_ms"}
    copy = RESULTS / "verification-20260920-main-20260920T092926Z/fresh-presentation/artifacts/run"
    require(all((copy / name).read_bytes() == (RESULTS / RUNS["fresh_20"] / name).read_bytes()
                for name in ("rankings.json", "metrics.json", "run.json")), "Presentation copy differs")
    return json_numbers({
        "status": "PASS", "scope": "Offline audit by an AI agent; no database, model calls, new retrieval or new quality experiment",
        "absolute_tolerance": TOLERANCE, "formula_implementation": "stdlib fractions.Fraction; no project metric/ranking imports",
        "metric_values_checked": sum(report["metric_values_checked"] for report in reports.values()),
        "generation_run_metric_values_checked": sum(reports[label]["metric_values_checked"] for label in PREPARED),
        "integrity": integrity,
        "frozen_history": {"prompts_byte_identical": prompts_identical, "prompt_sha256": digest(frozen / "prompts.json"),
                           "v1_response_format_present": False, "v2_response_format": "json_schema",
                           "escaping_change_between_frozen_prompts_supported": False},
        "runs": reports, "cached_replay_comparisons": replays,
        "fresh_20_presentation_copy_is_same_run": True, "recorded_preparation_costs": costs,
    })


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, help="Create a new audit JSON; existing files are never overwritten")
    args = parser.parse_args()
    report = audit()
    if args.output:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        with args.output.open("x", encoding="utf-8") as handle:
            json.dump(report, handle, ensure_ascii=False, indent=2)
            handle.write("\n")
    print(f"PASS: {report['metric_values_checked']} metric values across {len(RUNS)} saved runs; "
          f"{len(report['cached_replay_comparisons'])} x 45 cached replay rankings match main.")
    print("Generation sets: main, 19 September, 20 September (1701 metric values). Replays are not independent quality experiments.")
    print("Frozen v1/v2 prompts are byte-identical; JSON schema is present in v2 only. No models or database used.")


if __name__ == "__main__":
    main()
