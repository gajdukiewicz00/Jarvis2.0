"""Recompute the frozen HCR benchmark metrics from saved ranked runs.

This module uses only the standard library. Errors (including missing runs) stay
in every macro-average denominator and contribute zero to retrieval metrics.
"""

from __future__ import annotations

import argparse
import json
import math
from collections import Counter
from pathlib import Path
from typing import Any


CATEGORIES = (
    "direct_fact",
    "paraphrase",
    "identifier",
    "similar_records",
    "multi_memory",
)
MODES = ("semantic", "classification", "hybrid")
DEFAULT_KS = (1, 3, 5)


def _nonempty_string(value: Any, label: str) -> str:
    if not isinstance(value, str) or not value.strip():
        raise ValueError(f"{label} must be a nonempty string")
    return value


def validate_benchmark(benchmark: dict[str, Any]) -> None:
    """Validate the agreed 20-memory / 15-query pilot, without retrieval access."""
    memories = benchmark.get("memories")
    queries = benchmark.get("queries")
    if not isinstance(memories, list) or len(memories) != 20:
        raise ValueError("benchmark must contain exactly 20 memories")
    if not isinstance(queries, list) or len(queries) != 15:
        raise ValueError("benchmark must contain exactly 15 queries")
    memory_ids: set[str] = set()
    for memory in memories:
        memory_id = _nonempty_string(memory.get("memory_id"), "memory_id")
        if memory_id in memory_ids:
            raise ValueError(f"duplicate memory_id: {memory_id}")
        memory_ids.add(memory_id)
        _nonempty_string(memory.get("text"), f"{memory_id}.text")
    query_ids: set[str] = set()
    categories: Counter[str] = Counter()
    for query in queries:
        query_id = _nonempty_string(query.get("query_id"), "query_id")
        if query_id in query_ids:
            raise ValueError(f"duplicate query_id: {query_id}")
        query_ids.add(query_id)
        _nonempty_string(query.get("query"), f"{query_id}.query")
        category = query.get("category")
        if category not in CATEGORIES:
            raise ValueError(f"{query_id}: unknown category {category!r}")
        categories[category] += 1
        relevant = query.get("relevant_memory_ids")
        if not isinstance(relevant, list) or not relevant:
            raise ValueError(f"{query_id}: relevant_memory_ids must be a nonempty list")
        for memory_id in relevant:
            _nonempty_string(memory_id, f"{query_id}.relevant_memory_ids entry")
        if len(set(relevant)) != len(relevant):
            raise ValueError(f"{query_id}: duplicate relevant_memory_ids")
        if set(relevant) - memory_ids:
            raise ValueError(f"{query_id}: unknown relevant_memory_ids {set(relevant) - memory_ids}")
        if category == "multi_memory" and len(relevant) not in (2, 3):
            raise ValueError(f"{query_id}: multi_memory requires 2 or 3 relevant memories")
        if category != "multi_memory" and len(relevant) != 1:
            raise ValueError(f"{query_id}: this category requires one relevant memory")
    if any(categories[category] != 3 for category in CATEGORIES):
        raise ValueError("benchmark must contain exactly three queries per category")


def query_metrics(
    relevant_memory_ids: list[str], retrieved_memory_ids: list[str], k: int
) -> dict[str, float]:
    """Compute Hit@k, Recall@k and truncated MRR@k for one unique ranking."""
    if isinstance(k, bool) or not isinstance(k, int) or k < 1:
        raise ValueError("k must be a positive integer")
    relevant = set(relevant_memory_ids)
    if not relevant or len(relevant) != len(relevant_memory_ids):
        raise ValueError("relevant_memory_ids must be nonempty and unique")
    if len(set(retrieved_memory_ids)) != len(retrieved_memory_ids):
        raise ValueError("retrieved_memory_ids must be unique")
    top = retrieved_memory_ids[:k]
    found = relevant.intersection(top)
    first = next((rank for rank, item in enumerate(top, 1) if item in relevant), None)
    return {
        "hit": float(bool(found)),
        "recall": len(found) / len(relevant),
        "mrr": 1.0 / first if first is not None else 0.0,
    }


def _validate_results(run: dict[str, Any], valid_memory_ids: set[str]) -> list[str]:
    label = f"{run['mode']}/{run['query_id']}"
    results = run.get("results")
    if not isinstance(results, list):
        raise ValueError(f"{label}: results must be a list")
    seen: set[str] = set()
    ranking: list[str] = []
    for expected_rank, result in enumerate(results, 1):
        memory_id = result.get("memory_id")
        if memory_id not in valid_memory_ids:
            raise ValueError(f"{label}: unknown result memory_id {memory_id!r}")
        if memory_id in seen:
            raise ValueError(f"{label}: duplicate result memory_id {memory_id}")
        seen.add(memory_id)
        rank = result.get("rank")
        if isinstance(rank, bool) or not isinstance(rank, int) or rank != expected_rank:
            raise ValueError(f"{label}: ranks must be contiguous from 1 in list order")
        score = result.get("score")
        if isinstance(score, bool) or not isinstance(score, (int, float)) or not math.isfinite(score):
            raise ValueError(f"{label}: {memory_id} score must be a finite number")
        ranking.append(memory_id)
    error = run.get("error")
    if error is not None and (not isinstance(error, str) or not error.strip()):
        raise ValueError(f"{label}: error must be null or a nonempty diagnostic string")
    return ranking


def _average(rows: list[dict[str, Any]], ks: tuple[int, ...]) -> dict[str, Any]:
    return {
        "query_count": len(rows),
        "error_count": sum(row["error"] is not None for row in rows),
        "metrics": {
            str(k): {
                metric: sum(row["metrics"][str(k)][metric] for row in rows) / len(rows)
                for metric in ("hit", "recall", "mrr")
            }
            for k in ks
        },
    }


def evaluate(
    benchmark: dict[str, Any],
    runs: list[dict[str, Any]],
    ks: tuple[int, ...] = DEFAULT_KS,
    modes: tuple[str, ...] = MODES,
) -> dict[str, Any]:
    """Aggregate saved runs, with one denominator entry for every planned query.

    Run contract: {mode, query_id, results: [{memory_id, rank, score}],
    elapsed_ms, error: null | str}. Runtime is kept by the caller as auxiliary
    metadata; it does not affect retrieval quality. Missing runs are errors.
    """
    validate_benchmark(benchmark)
    if not ks or any(isinstance(k, bool) or not isinstance(k, int) or k < 1 for k in ks):
        raise ValueError("ks must contain positive integers")
    if len(set(ks)) != len(ks):
        raise ValueError("ks must be unique")
    if not modes or len(set(modes)) != len(modes) or any(mode not in MODES for mode in modes):
        raise ValueError("modes must be a nonempty unique subset of the three defined modes")
    valid_memory_ids = {memory["memory_id"] for memory in benchmark["memories"]}
    valid_query_ids = {query["query_id"] for query in benchmark["queries"]}
    indexed: dict[tuple[str, str], tuple[dict[str, Any], list[str]]] = {}
    for run in runs:
        key = (run.get("mode"), run.get("query_id"))
        if key[0] not in modes or key[1] not in valid_query_ids:
            raise ValueError(f"unknown run mode/query_id: {key}")
        if key in indexed:
            raise ValueError(f"duplicate run mode/query_id: {key}")
        indexed[key] = (run, _validate_results(run, valid_memory_ids))
    report: dict[str, Any] = {"ks": list(ks), "by_mode": {}}
    for mode in modes:
        per_query: list[dict[str, Any]] = []
        multi_memory: list[dict[str, Any]] = []
        for query in benchmark["queries"]:
            query_id = query["query_id"]
            entry = indexed.get((mode, query_id))
            if entry is None:
                error, retrieved = "missing_run", []
            else:
                run, ranking = entry
                error = run.get("error")
                retrieved = ranking if error is None else []
            relevant = query["relevant_memory_ids"]
            per_query.append({
                "query_id": query_id,
                "category": query["category"],
                "error": error,
                "relevant_memory_ids": relevant,
                "retrieved_memory_ids": retrieved,
                "metrics": {str(k): query_metrics(relevant, retrieved, k) for k in ks},
            })
            if query["category"] == "multi_memory":
                multi_memory.append({
                    "query_id": query_id,
                    "relevant_count": len(relevant),
                    "at_k": {
                        str(k): {
                            "all_retrieved": set(relevant).issubset(retrieved[:k]),
                            "feasible": k >= len(relevant),
                        }
                        for k in ks
                    },
                })
        report["by_mode"][mode] = {
            "overall": _average(per_query, ks),
            "by_category": {
                category: _average([row for row in per_query if row["category"] == category], ks)
                for category in CATEGORIES
            },
            "per_query": per_query,
            "multi_memory": multi_memory,
        }
    return report


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--benchmark", type=Path, required=True)
    parser.add_argument("--runs", type=Path, required=True, help="JSON array or JSONL run records")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    benchmark = json.loads(args.benchmark.read_text(encoding="utf-8"))
    run_text = args.runs.read_text(encoding="utf-8")
    if run_text.lstrip().startswith("["):
        runs = json.loads(run_text)
    else:
        runs = [json.loads(line) for line in run_text.splitlines() if line.strip()]
    report = evaluate(benchmark, runs)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
