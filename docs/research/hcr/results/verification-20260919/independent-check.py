#!/usr/bin/env python3
"""Read-only independent HCR v2 verification; Python standard library only.

No project modules, model clients, databases, Docker or Java are invoked.
Writes one NEW verification JSON; refuses to overwrite existing evidence.
"""
import argparse
from collections import Counter
from datetime import datetime, timezone
from fractions import Fraction
import hashlib
import json
import math
from pathlib import Path
import platform
import sys


MODES = ("semantic", "classification", "hybrid")
KS = (1, 3, 5)
COSINE_TOLERANCE = 2e-6
METRIC_TOLERANCE = 1e-12


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def text_sha(text):
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def read(path):
    return json.loads(Path(path).read_text(encoding="utf-8"))


def cosine(first, second):
    numerator = math.fsum(x * y for x, y in zip(first, second))
    denominator = math.sqrt(math.fsum(x * x for x in first) * math.fsum(x * x for x in second))
    return numerator / denominator


def independent_metrics(gold, retrieved, k, error=False):
    """Exact rationals, preserving an errored query in the denominator."""
    top = [] if error else retrieved[:k]
    positions = [index for index, mid in enumerate(top, 1) if mid in gold]
    return {
        "hit": Fraction(int(bool(positions))),
        "recall": Fraction(len(set(top).intersection(gold)), len(gold)),
        "mrr": Fraction(1, positions[0]) if positions else Fraction(0),
    }


def independent_rrf(first, second):
    """IDs only: no source scores participate in this independent formula."""
    scores = {}
    for sequence in (first[:10], second[:10]):
        require(len(sequence) == len(set(sequence)), "Duplicate RRF input")
        for rank, mid in enumerate(sequence, 1):
            scores[mid] = scores.get(mid, 0.0) + 1.0 / (60 + rank)
    return sorted(scores, key=lambda mid: (-scores[mid], mid))[:5], scores


def self_checks():
    require(cosine([1, 0], [0, 1]) == 0, "Cosine orthogonality")
    require(cosine([1, 0], [-1, 0]) == -1, "Cosine opposite vectors")
    require(independent_metrics({"a", "b", "c"}, ["x", "b", "z", "a"], 3)
            == {"hit": 1, "recall": Fraction(1, 3), "mrr": Fraction(1, 2)}, "Metric example")
    require(independent_metrics({"a"}, ["a"], 1, error=True)
            == {"hit": 0, "recall": 0, "mrr": 0}, "Errored query is zero")
    ordered, scores = independent_rrf(["b", "a"], ["a", "b"])
    require(ordered == ["a", "b"] and scores["a"] == scores["b"], "RRF tie by ID")
    ordered, scores = independent_rrf(["a"], ["b"])
    require(ordered == ["a", "b"] and scores["a"] == 1 / 61, "Absent RRF contribution")


def verify(repo):
    results = repo / "docs/research/hcr/results"
    frozen, prepared, run = (results / name for name in ("frozen-v2", "prepared-v2", "run-v2"))
    manifest, prepared_manifest, run_meta = (read(path) for path in (
        frozen / "manifest.json", prepared / "prepared-manifest.json", run / "run.json"))
    hash_checks = []

    def check_hash(path, expected):
        actual = sha(path)
        require(actual == expected, f"SHA-256 mismatch: {path}")
        hash_checks.append({"file": str(path.relative_to(repo)), "sha256": actual})

    for relative, expected in manifest["sources"].items():
        check_hash(repo / relative, expected)
    for relative, expected in manifest["frozen_files"].items():
        check_hash(frozen / relative, expected)
    code_hash = hashlib.sha256(json.dumps(manifest["sources"], sort_keys=True).encode()).hexdigest()
    require(code_hash == manifest["code_sha256"], "Aggregate source hash")
    require(prepared_manifest["manifest_sha256"] == sha(frozen / "manifest.json")
            == run_meta["frozen_manifest_sha256"], "Frozen manifest chain")
    require(sha(prepared / "prepared-manifest.json") == run_meta["prepared_manifest_sha256"], "Prepared manifest chain")
    for relative, expected in prepared_manifest["files"].items():
        check_hash(prepared / relative, expected)
    for relative, expected in run_meta["outputs"].items():
        check_hash(run / relative, expected)

    benchmark, config, prompts = (read(frozen / filename) for filename in ("benchmark.json", "protocol.json", "prompts.json"))
    memories = {item["memory_id"]: item for item in benchmark["memories"]}
    queries = {item["query_id"]: item for item in benchmark["queries"]}
    require(len(memories) == len(benchmark["memories"]) == 20, "Unique 20 memories")
    require(len(queries) == len(benchmark["queries"]) == 15, "Unique 15 queries")
    category_counts = Counter(q["category"] for q in queries.values())
    require(len(category_counts) == 5 and set(category_counts.values()) == {3}, "Five balanced categories")
    require(all(mid.isascii() for mid in memories), "ASCII IDs have Python/C-collation equivalent ties")
    require(config["search"]["candidate_limit"] == 10 and config["search"]["result_limit"] == 5
            and config["search"]["rrf_k"] == 60 and config["search"]["rrf_weights"] == [1, 1], "Frozen RRF contract")
    require(config["metrics"]["ks"] == list(KS), "Frozen k values")
    require(read(frozen / "memory_inputs.json") == benchmark["memories"], "Separate memory inputs")
    require(read(frozen / "query_inputs.json")
            == [{"query_id": q["query_id"], "query": q["query"]} for q in benchmark["queries"]], "Query inputs exclude gold and memory texts")

    expected_files = {"provenance.json"}
    representations = {}
    embedding_count = 0
    for kind, items, id_key, text_key, prompt_key in (
        ("memories", memories, "memory_id", "text", "memory"),
        ("queries", queries, "query_id", "query", "query"),
    ):
        for identity, original in items.items():
            expected_files.add(f"{kind}/{identity}.json")
            item = read(prepared / kind / (identity + ".json"))
            representations[identity] = item
            require(item[id_key] == identity and item[text_key] == original[text_key], f"Input identity {identity}")
            require("relevant_memory_ids" not in item, f"No gold in generation representation {identity}")
            classification = item["classification"]
            raw = json.loads(classification["raw_response"])
            require(set(raw) == {"classifications"}, f"Raw JSON shape {identity}")
            descriptions = raw["classifications"]
            require(len(descriptions) == 3 and all(isinstance(x, str) and x.strip() for x in descriptions), f"Three strings {identity}")
            descriptions = [x.strip() for x in descriptions]
            require(len(set(descriptions)) == 3 and descriptions == classification["classifications"], f"Distinct descriptions {identity}")
            require(classification["input_sha256"] == text_sha(item[text_key]), f"Generation input hash {identity}")
            require(classification["prompt_sha256"] == text_sha(prompts[prompt_key]), f"Generation prompt hash {identity}")
            require(classification["model"] == config["generation"]["model"], f"Model name {identity}")
            require(len(item["classification_embeddings"]) == 3, f"Three classification vectors {identity}")
            if kind == "memories":
                require(len(item["chunks"]) == len(item["embeddings"]) > 0, f"Aligned chunks {identity}")
                # All records in this particular frozen pilot fit one production chunk.
                require(item["chunks"] == ["user: " + original["text"]], f"Pilot original content is embedded {identity}")
                vectors = item["embeddings"] + item["classification_embeddings"]
            else:
                vectors = [item["embedding"]] + item["classification_embeddings"]
            for vector in vectors:
                require(len(vector) == 384 and all(math.isfinite(x) for x in vector)
                        and math.fsum(x * x for x in vector) > 0, f"Valid real-vector artifact {identity}")
                embedding_count += 1
    require(set(prepared_manifest["files"]) == expected_files, "Prepared manifest exact membership")
    ledger = [json.loads(line) for line in (prepared / "progress.jsonl").read_text().splitlines()]
    require(len(ledger) == 35 and len({x["file"] for x in ledger}) == 35, "Prepared ledger exact cardinality")
    require({x["file"] for x in ledger} == expected_files - {"provenance.json"}, "Prepared ledger exact IDs")
    for item in ledger:
        check_hash(prepared / item["file"], item["sha256"])

    runs, saved_metrics = read(run / "rankings.json"), read(run / "metrics.json")
    indexed = {(item["mode"], item["query_id"]): item for item in runs}
    require(len(runs) == len(indexed) == 45 and set(indexed) == {(m, q) for m in MODES for q in queries}, "All 45 unique method/query pairs")
    require(run_meta["status"] == "technically_valid", "Technically valid final run")
    contexts = 0
    for (mode, qid), item in indexed.items():
        require(item["error"] is None, f"No final retrieval errors {mode}/{qid}")
        require(math.isfinite(item["elapsed_ms"]) and item["elapsed_ms"] >= 0, f"Finite time {mode}/{qid}")
        require(item["results"] == item["candidates"][:5] and len(item["results"]) <= 5, f"Top5 {mode}/{qid}")
        for sequence in (item["results"], item["candidates"]):
            require(len({hit["memory_id"] for hit in sequence}) == len(sequence), f"Unique IDs {mode}/{qid}")
            require(all(hit["rank"] == rank for rank, hit in enumerate(sequence, 1)), f"1-based contiguous ranks {mode}/{qid}")
            require(all(hit["memory_id"] in memories and math.isfinite(hit["score"]) for hit in sequence), f"Known IDs/finite scores {mode}/{qid}")
            require(sequence == sorted(sequence, key=lambda hit: (-hit["score"], hit["memory_id"])), f"Score/ID ordering {mode}/{qid}")
        require(item["context"] == [{"memory_id": hit["memory_id"], "text": memories[hit["memory_id"]]["text"]}
                                    for hit in item["results"]], f"Original contexts {mode}/{qid}")
        contexts += len(item["context"])

    cosine_candidates = rrf_scores = 0
    cosine_differences, rrf_differences = [], []
    for qid in queries:
        query = representations[qid]
        for mode in ("semantic", "classification"):
            scores = {}
            for mid in memories:
                memory = representations[mid]
                if mode == "semantic":
                    scores[mid] = max(cosine(query["embedding"], vector) for vector in memory["embeddings"])
                else:
                    pairs = [cosine(qv, mv) for qv in query["classification_embeddings"] for mv in memory["classification_embeddings"]]
                    require(len(pairs) == 9, "Exactly nine pairs per memory/query")
                    scores[mid] = max(pairs)
            filtered = [mid for mid in scores if scores[mid] >= config["search"]["min_similarity"]]
            ordered = sorted(filtered, key=lambda mid: (-scores[mid], mid))[:10]
            actual = indexed[mode, qid]["candidates"]
            require(ordered == [hit["memory_id"] for hit in actual], f"Independent cosine ranking {mode}/{qid}")
            for hit in actual:
                delta = abs(scores[hit["memory_id"]] - hit["score"])
                require(delta <= COSINE_TOLERANCE, f"Independent cosine score {mode}/{qid}")
                cosine_differences.append(delta)
                cosine_candidates += 1
        order, scores = independent_rrf(*[
            [hit["memory_id"] for hit in indexed[mode, qid]["candidates"]] for mode in ("semantic", "classification")])
        actual = indexed["hybrid", qid]["results"]
        require(order == [hit["memory_id"] for hit in actual], f"Independent RRF ranking {qid}")
        for hit in actual:
            delta = abs(scores[hit["memory_id"]] - hit["score"])
            require(delta <= METRIC_TOLERANCE, f"Independent RRF score {qid}")
            rrf_differences.append(delta)
            rrf_scores += 1
        require(indexed["hybrid", qid]["elapsed_ms"] >= indexed["semantic", qid]["elapsed_ms"]
                + indexed["classification", qid]["elapsed_ms"], f"Hybrid time contains both SQL durations {qid}")

    exact, calculated, exact_averages = {}, {}, {}
    numerical_comparisons = []

    def compare(left, right, path):
        if isinstance(left, dict):
            require(set(left) == set(right), f"Keys {path}")
            for key in left:
                compare(left[key], right[key], path + "/" + key)
        elif isinstance(left, list):
            require(len(left) == len(right), f"List length {path}")
            for i, (first, second) in enumerate(zip(left, right)):
                compare(first, second, path + f"/{i}")
        elif isinstance(left, float):
            delta = abs(left - right)
            require(delta <= METRIC_TOLERANCE, f"Numeric metric {path}: {left} != {right}")
            numerical_comparisons.append(delta)
        else:
            require(left == right, f"Field {path}")

    for mode in MODES:
        per_query, compound = [], []
        for qid, query in queries.items():
            saved = indexed[mode, qid]
            ids = [hit["memory_id"] for hit in saved["results"]] if saved["error"] is None else []
            gold = set(query["relevant_memory_ids"])
            require(gold and gold.issubset(memories) and len(gold) == len(query["relevant_memory_ids"]), f"Gold IDs {qid}")
            row = {"query_id": qid, "category": query["category"], "error": saved["error"],
                   "relevant_memory_ids": query["relevant_memory_ids"], "retrieved_memory_ids": ids, "metrics": {}}
            for k in KS:
                value = independent_metrics(gold, ids, k, error=saved["error"] is not None)
                exact[mode, qid, k] = value
                row["metrics"][str(k)] = {key: float(number) for key, number in value.items()}
            per_query.append(row)
            if query["category"] == "multi_memory":
                compound.append({"query_id": qid, "relevant_count": len(gold), "at_k": {
                    str(k): {"all_retrieved": gold <= set(ids[:k]), "feasible": k >= len(gold)} for k in KS}})

        def average(rows):
            return {"query_count": len(rows), "error_count": sum(row["error"] is not None for row in rows),
                    "metrics": {str(k): {metric: float(sum((exact[mode, row["query_id"], k][metric]
                        for row in rows), Fraction(0)) / len(rows)) for metric in ("hit", "recall", "mrr")} for k in KS}}

        calculated[mode] = {"overall": average(per_query), "by_category": {
            category: average([row for row in per_query if row["category"] == category]) for category in sorted(category_counts)},
            "per_query": per_query, "multi_memory": compound}
        exact_averages[mode] = {str(k): {metric: str(sum((exact[mode, qid, k][metric] for qid in queries),
            Fraction(0)) / len(queries)) for metric in ("hit", "recall", "mrr")} for k in KS}
        compare(calculated[mode], saved_metrics["by_mode"][mode], mode)
    require(saved_metrics["ks"] == list(KS), "Saved metric cutoffs")

    v1_prompt, v2_prompt = results / "frozen-v1/prompts.json", frozen / "prompts.json"
    require(v1_prompt.read_bytes() == v2_prompt.read_bytes(), "Historical v1/v2 prompts are identical")
    versions = {str(path.relative_to(repo)): sha(path) for path in (v1_prompt, v2_prompt, repo / "scripts/hcr/prompts.json")}
    # Independent rerun of every recorded digest at the end catches concurrent drift.
    for entry in hash_checks:
        require(sha(repo / entry["file"]) == entry["sha256"], f"Concurrent artifact change: {entry['file']}")
    return {
        "status": "passed", "created_at": datetime.now(timezone.utc).isoformat(), "python": platform.python_version(),
        "scope": "Own standard-library cosine/RRF/exact-rational metrics; no project imports, DB, models, Java or Docker",
        "checker_sha256": sha(Path(__file__)), "code_sha256": code_hash,
        "input_manifests": {"frozen": sha(frozen / "manifest.json"), "prepared": sha(prepared / "prepared-manifest.json"), "run": sha(run / "run.json")},
        "checks": {"hash_comparisons": len(hash_checks), "representations": len(representations), "embedding_vectors": embedding_count,
            "runs": len(runs), "original_contexts": contexts, "independent_cosine_candidates": cosine_candidates,
            "cosine_max_abs_difference": max(cosine_differences), "cosine_abs_tolerance": COSINE_TOLERANCE,
            "independent_rrf_scores": rrf_scores, "rrf_max_abs_difference": max(rrf_differences),
            "metric_values": len(numerical_comparisons), "metric_max_abs_difference": max(numerical_comparisons),
            "metric_abs_tolerance": METRIC_TOLERANCE, "all_full_set_feasibility_fields_match": True,
            "source_and_input_hashes_unchanged_during_verification": True, "generation_inputs_exclude_gold": True},
        "historical_prompt_correction": {"v1_v2_byte_identical": True, "sha256": versions,
            "conclusion": "The prior claim that JSON prompt escaping changed in v2 is contradicted by saved artifacts. The documented correction is response_format transport/schema only."},
        "exact_overall_fractions": exact_averages, "independent_results": calculated, "verified_files": hash_checks,
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", type=Path, default=Path(__file__).resolve().parents[5])
    parser.add_argument("--output", type=Path, default=Path(__file__).with_suffix(".json"))
    args = parser.parse_args()
    require(not args.output.exists(), "Output already exists; select a new path to preserve verification evidence")
    self_checks()
    try:
        report = verify(args.repo.resolve())
    except Exception as error:
        report = {"status": "failed", "created_at": datetime.now(timezone.utc).isoformat(),
                  "error": f"{type(error).__name__}: {error}", "checker_sha256": sha(Path(__file__))}
    with args.output.open("x", encoding="utf-8") as stream:
        json.dump(report, stream, ensure_ascii=False, indent=2, allow_nan=False)
        stream.write("\n")
    print(json.dumps({key: report[key] for key in ("status", "checks", "error") if key in report}, ensure_ascii=False, indent=2))
    return 0 if report["status"] == "passed" else 1


if __name__ == "__main__":
    sys.exit(main())
