"""Deterministic memory-level aggregation and equal-weight reciprocal rank fusion."""
import math


def rank_scores(scores, limit):
    if limit < 1:
        raise ValueError("limit must be positive")
    if any(not math.isfinite(value) for value in scores.values()):
        raise ValueError("non-finite retrieval score")
    ordered = sorted(scores.items(), key=lambda item: (-item[1], item[0]))[:limit]
    return [dict(memory_id=key, rank=i, score=value)
            for i, (key, value) in enumerate(ordered, 1)]


def aggregate_max(hits, limit=10):
    """Aggregate ALL chunk/classification hits before limiting unique memories."""
    scores = {}
    for hit in hits:
        key, score = hit["memory_id"], float(hit["score"])
        if not math.isfinite(score):
            raise ValueError("non-finite retrieval score")
        scores[key] = max(scores.get(key, -math.inf), score)
    return rank_scores(scores, limit)


def rrf(semantic, classification, candidate_limit=10, limit=5, constant=60):
    if constant < 0 or candidate_limit < 1:
        raise ValueError("invalid RRF parameters")
    scores = {}
    for results in (semantic, classification):
        seen = set()
        for expected_rank, hit in enumerate(results[:candidate_limit], 1):
            key = hit["memory_id"]
            if key in seen or hit["rank"] != expected_rank:
                raise ValueError("RRF requires unique memory IDs and contiguous 1-based ranks")
            seen.add(key)
            scores[key] = scores.get(key, 0.0) + 1.0 / (constant + expected_rank)
    return rank_scores(scores, limit)
