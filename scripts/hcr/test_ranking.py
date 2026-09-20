import unittest
from ranking import aggregate_max, rrf


class RankingTest(unittest.TestCase):
    def test_dedup_precedes_limit_and_ties_use_id(self):
        hits = [{"memory_id": "b", "score": .9}, {"memory_id": "b", "score": .8},
                {"memory_id": "a", "score": .9}, {"memory_id": "c", "score": .7}]
        self.assertEqual(aggregate_max(hits, 2), [
            {"memory_id": "a", "rank": 1, "score": .9},
            {"memory_id": "b", "rank": 2, "score": .9}])

    def test_rrf_manual_answer_and_absence(self):
        a = aggregate_max([dict(memory_id="a", score=.9), dict(memory_id="b", score=.8)])
        b = aggregate_max([dict(memory_id="b", score=.95), dict(memory_id="c", score=.8)])
        result = rrf(a, b)
        self.assertEqual([r["memory_id"] for r in result], ["b", "a", "c"])
        self.assertAlmostEqual(result[0]["score"], 1/61 + 1/62)
        self.assertAlmostEqual(result[1]["score"], 1/61)
        self.assertAlmostEqual(result[2]["score"], 1/62)

    def test_stable_tie_and_no_raw_score_addition(self):
        left = [dict(memory_id="z", rank=1, score=1000)]
        right = [dict(memory_id="a", rank=1, score=-1000)]
        self.assertEqual([r["memory_id"] for r in rrf(left, right)], ["a", "z"])

    def test_classification_max_all_pairs(self):
        hits = [dict(memory_id="a", score=s) for s in [.1, .3, .2, .8, .4, .5, .7, .6, .0]]
        self.assertEqual(aggregate_max(hits)[0]["score"], .8)

    def test_duplicates_are_rejected(self):
        with self.assertRaises(ValueError):
            rrf([dict(memory_id="a", rank=1), dict(memory_id="a", rank=2)], [])


if __name__ == "__main__":
    unittest.main()
