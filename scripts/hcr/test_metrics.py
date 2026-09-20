"""Hand-calculated checks; these never execute benchmark retrieval."""

import copy
import json
import math
import unittest
from pathlib import Path

from scripts.hcr.metrics import CATEGORIES, MODES, evaluate, query_metrics, validate_benchmark


BENCHMARK = json.loads(Path(__file__).with_name("benchmark.json").read_text(encoding="utf-8"))


def perfect_runs():
    return [
        {
            "mode": mode,
            "query_id": query["query_id"],
            "results": [
                {"memory_id": memory_id, "rank": rank, "score": 1.0 / rank}
                for rank, memory_id in enumerate(query["relevant_memory_ids"], 1)
            ],
            "elapsed_ms": 0.0,
            "error": None,
        }
        for mode in MODES
        for query in BENCHMARK["queries"]
    ]


class QueryMetricsTest(unittest.TestCase):
    def test_truncation_partial_recall_and_first_reciprocal_rank(self):
        relevant = ["a", "b", "c"]
        ranking = ["x", "b", "y", "a", "z"]
        self.assertEqual(query_metrics(relevant, ranking, 1), {"hit": 0.0, "recall": 0.0, "mrr": 0.0})
        self.assertEqual(query_metrics(relevant, ranking, 3), {"hit": 1.0, "recall": 1 / 3, "mrr": 1 / 2})
        self.assertEqual(query_metrics(relevant, ranking, 5), {"hit": 1.0, "recall": 2 / 3, "mrr": 1 / 2})

    def test_first_rank_and_empty_ranking(self):
        self.assertEqual(query_metrics(["a"], ["a"], 5), {"hit": 1.0, "recall": 1.0, "mrr": 1.0})
        self.assertEqual(query_metrics(["a"], [], 5), {"hit": 0.0, "recall": 0.0, "mrr": 0.0})

    def test_duplicates_are_not_silently_repaired(self):
        with self.assertRaisesRegex(ValueError, "unique"):
            query_metrics(["a"], ["a", "a"], 3)
        with self.assertRaisesRegex(ValueError, "unique"):
            query_metrics(["a", "a"], ["a"], 3)

    def test_invalid_k(self):
        for k in (0, -1, True, 1.5):
            with self.subTest(k=k), self.assertRaises(ValueError):
                query_metrics(["a"], ["a"], k)


class BenchmarkValidationTest(unittest.TestCase):
    def test_fixed_benchmark_shape(self):
        validate_benchmark(BENCHMARK)
        self.assertTrue(all(len(memory["text"]) >= 100 for memory in BENCHMARK["memories"]))

    def test_duplicate_memory_id(self):
        benchmark = copy.deepcopy(BENCHMARK)
        benchmark["memories"][1]["memory_id"] = "m01"
        with self.assertRaisesRegex(ValueError, "duplicate memory_id"):
            validate_benchmark(benchmark)

    def test_unknown_gold_reference(self):
        benchmark = copy.deepcopy(BENCHMARK)
        benchmark["queries"][0]["relevant_memory_ids"] = ["m99"]
        with self.assertRaisesRegex(ValueError, "unknown relevant_memory_ids"):
            validate_benchmark(benchmark)

    def test_category_balance(self):
        benchmark = copy.deepcopy(BENCHMARK)
        benchmark["queries"][0]["category"] = "identifier"
        with self.assertRaisesRegex(ValueError, "three queries per category"):
            validate_benchmark(benchmark)

    def test_compound_queries_need_multiple_memories(self):
        benchmark = copy.deepcopy(BENCHMARK)
        benchmark["queries"][-1]["relevant_memory_ids"] = ["m16"]
        with self.assertRaisesRegex(ValueError, "requires 2 or 3"):
            validate_benchmark(benchmark)


class EvaluationTest(unittest.TestCase):
    def test_macro_averages_and_all_categories(self):
        report = evaluate(BENCHMARK, perfect_runs())
        self.assertEqual(report["ks"], [1, 3, 5])
        for mode in MODES:
            result = report["by_mode"][mode]
            self.assertEqual(result["overall"]["query_count"], 15)
            self.assertEqual(result["overall"]["error_count"], 0)
            self.assertEqual(result["overall"]["metrics"]["1"]["hit"], 1.0)
            self.assertAlmostEqual(result["overall"]["metrics"]["1"]["recall"], (12 + 1 / 3 + 1 / 2 + 1 / 2) / 15)
            self.assertEqual(result["overall"]["metrics"]["3"], {"hit": 1.0, "recall": 1.0, "mrr": 1.0})
            self.assertEqual(set(result["by_category"]), set(CATEGORIES))
            self.assertTrue(all(group["query_count"] == 3 for group in result["by_category"].values()))
            self.assertAlmostEqual(result["by_category"]["multi_memory"]["metrics"]["1"]["recall"], 4 / 9)

    def test_error_remains_in_denominator_even_with_partial_results(self):
        runs = perfect_runs()
        runs[0]["error"] = "embedding request failed"
        result = evaluate(BENCHMARK, runs)["by_mode"]["semantic"]
        self.assertEqual(result["overall"]["query_count"], 15)
        self.assertEqual(result["overall"]["error_count"], 1)
        self.assertAlmostEqual(result["overall"]["metrics"]["5"]["hit"], 14 / 15)
        self.assertAlmostEqual(result["overall"]["metrics"]["5"]["mrr"], 14 / 15)
        self.assertAlmostEqual(result["by_category"]["direct_fact"]["metrics"]["5"]["recall"], 2 / 3)
        self.assertEqual(result["per_query"][0]["retrieved_memory_ids"], [])

    def test_missing_run_is_an_explicit_error(self):
        result = evaluate(BENCHMARK, perfect_runs()[1:])["by_mode"]["semantic"]
        self.assertEqual(result["per_query"][0]["error"], "missing_run")
        self.assertEqual(result["overall"]["error_count"], 1)
        self.assertAlmostEqual(result["overall"]["metrics"]["5"]["hit"], 14 / 15)

    def test_full_retrieval_and_feasibility(self):
        rows = evaluate(BENCHMARK, perfect_runs())["by_mode"]["semantic"]["multi_memory"]
        self.assertEqual([row["relevant_count"] for row in rows], [3, 2, 2])
        for row in rows:
            self.assertEqual(row["at_k"]["1"], {"all_retrieved": False, "feasible": False})
            self.assertEqual(row["at_k"]["3"], {"all_retrieved": True, "feasible": True})
        runs = perfect_runs()
        compound = next(run for run in runs if run["mode"] == "semantic" and run["query_id"] == "q13")
        compound["results"] = compound["results"][:2]
        row = evaluate(BENCHMARK, runs)["by_mode"]["semantic"]["multi_memory"][0]
        self.assertEqual(row["at_k"]["3"], {"all_retrieved": False, "feasible": True})

    def test_duplicate_run_rejected(self):
        runs = perfect_runs()
        runs.append(copy.deepcopy(runs[0]))
        with self.assertRaisesRegex(ValueError, "duplicate run"):
            evaluate(BENCHMARK, runs)

    def test_bad_result_contract_rejected(self):
        for change, message in (
            ({"rank": 0}, "contiguous"),
            ({"rank": True}, "contiguous"),
            ({"memory_id": "m99"}, "unknown result"),
            ({"score": math.nan}, "finite"),
            ({"score": True}, "finite"),
        ):
            with self.subTest(change=change):
                runs = perfect_runs()
                runs[0]["results"][0].update(change)
                with self.assertRaisesRegex(ValueError, message):
                    evaluate(BENCHMARK, runs)

    def test_duplicate_result_memory_rejected(self):
        runs = perfect_runs()
        duplicate = dict(runs[0]["results"][0], rank=2)
        runs[0]["results"].append(duplicate)
        with self.assertRaisesRegex(ValueError, "duplicate result memory_id"):
            evaluate(BENCHMARK, runs)


if __name__ == "__main__":
    unittest.main()
