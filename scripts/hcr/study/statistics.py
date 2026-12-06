"""Evaluation alone reads labels. Scenario-clustered inference; no model dependencies."""
from collections import defaultdict
import random


def quality(gold, retrieved, failed=False):
    if not gold or len(gold) != len(set(gold)):
        raise ValueError('Nonempty unique gold IDs required')
    ids = list(retrieved)[:5] if not failed else []
    if len(ids) != len(set(ids)):
        raise ValueError('Duplicate retrieved IDs')
    relevant = set(gold)
    matches = relevant.intersection(ids)
    return {'hit_at_5': float(bool(matches)), 'recall_at_5': len(matches) / len(relevant),
            'mrr_at_5': next((1 / rank for rank, mid in enumerate(ids, 1) if mid in relevant), 0.0),
            'all_sources': len(matches) == len(relevant)}


def percentile(values, proportion):
    ordered = sorted(values)
    x = (len(ordered) - 1) * proportion
    i = int(x)
    return ordered[i] + (ordered[min(i + 1, len(ordered) - 1)] - ordered[i]) * (x - i)


def paired_inference(differences, randomization_samples=100000, bootstrap_samples=10000,
                     randomization_seed=613021, bootstrap_seed=613022):
    """Each input is the mean of two paired query differences in one scenario.

    Two-sided Monte Carlo p=(1 + count(|permuted mean| >= |observed|))/(B+1).
    Percentile bootstrap resamples whole paired scenarios with replacement.
    """
    values = list(differences)
    if not values or randomization_samples < 1 or bootstrap_samples < 1:
        raise ValueError('Nonempty scenarios and positive sample counts required')
    n = len(values)
    mean = sum(values) / n
    rng = random.Random(randomization_seed)
    extreme = 0
    for _ in range(randomization_samples):
        permuted = sum(v if rng.getrandbits(1) else -v for v in values) / n
        extreme += abs(permuted) >= abs(mean) - 1e-14
    rng = random.Random(bootstrap_seed)
    bootstrap = [sum(values[rng.randrange(n)] for _ in range(n)) / n
                 for _ in range(bootstrap_samples)]
    return {'effect_recall_at_5': mean, 'scenario_count': n,
            'two_sided_p': (extreme + 1) / (randomization_samples + 1),
            'percentile_95_interval': [percentile(bootstrap, 0.025), percentile(bootstrap, 0.975)],
            'randomization_samples': randomization_samples, 'bootstrap_samples': bootstrap_samples,
            'randomization_seed': randomization_seed, 'bootstrap_seed': bootstrap_seed,
            'alpha': 0.05, 'practical_target_0_10_met': mean >= 0.10,
            'p_value_rule': '(1 + two-sided extreme sign flips) / (samples + 1)',
            'unit': 'scenario mean of two paired query differences'}


def summarize(rows, infer=True):
    groups = defaultdict(list)
    by_query = defaultdict(dict)
    for row in rows:
        groups[(row['mode'], 'all')].append(row)
        groups[(row['mode'], row['category'])].append(row)
        by_query[row['query_id']][row['mode']] = row
    summary = {}
    for (mode, category), records in groups.items():
        summary.setdefault(mode, {})[category] = {
            'queries': len(records), 'failures': sum(r['status'] != 'success' for r in records),
            **{metric: sum(r['metrics'][metric] for r in records) / len(records)
               for metric in ('hit_at_5', 'recall_at_5', 'mrr_at_5')},
            'all_sources_count': sum(r['metrics']['all_sources'] for r in records)}
    if infer:
        scenarios = defaultdict(list)
        for modes in by_query.values():
            scenarios[modes['semantic']['scenario_id']].append(
                modes['hybrid']['metrics']['recall_at_5'] - modes['semantic']['metrics']['recall_at_5'])
        if len(scenarios) != 50 or any(len(v) != 2 for v in scenarios.values()):
            raise ValueError('Primary inference requires exactly 50 scenarios with two paired questions each')
        summary['primary'] = paired_inference([sum(v) / 2 for _, v in sorted(scenarios.items())])
        summary['primary']['scenario_differences'] = {k: sum(v) / 2 for k, v in sorted(scenarios.items())}
    return summary
