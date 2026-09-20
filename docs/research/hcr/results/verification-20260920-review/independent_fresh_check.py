#!/usr/bin/env python3
"""Independent HCR arithmetic + provenance audit; imports only Python stdlib.

Uses no HCR functions, DB or models. Float64 cosine via math.fsum; exact rational
RRF and metrics via Fraction. Existing evidence output is never overwritten.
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

ROOT = Path(__file__).resolve().parents[5]
RESULTS = ROOT / 'docs/research/hcr/results'
MODES = ('semantic', 'classification', 'hybrid')
KS = (1, 3, 5)
TOL_COSINE = 2e-6
TOL_METRICS = 1e-12


def read(path):
    return json.loads(path.read_text(encoding='utf-8'))


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def require(condition, label):
    if not condition:
        raise AssertionError(label)


def cosine(a, b):
    return math.fsum(x * y for x, y in zip(a, b)) / math.sqrt(
        math.fsum(x * x for x in a) * math.fsum(y * y for y in b))


def rank(scores, limit):
    return sorted(scores, key=lambda key: (-scores[key], key))[:limit]


def fuse(branches, limit=5):
    scores = {}
    for ids in branches:
        require(len(ids) == len(set(ids)), 'unique fusion inputs')
        for position, memory_id in enumerate(ids[:10], start=1):
            scores[memory_id] = scores.get(memory_id, Fraction()) + Fraction(1, 60 + position)
    return rank(scores, limit), scores


def measure(gold, retrieved, k, error=False):
    top = [] if error else retrieved[:k]
    found = [position for position, key in enumerate(top, 1) if key in gold]
    return {'hit': Fraction(int(bool(found))),
            'recall': Fraction(len(set(top) & set(gold)), len(gold)),
            'mrr': Fraction(1, found[0]) if found else Fraction()}


def compact(value):
    if isinstance(value, Fraction):
        return {'float': float(value), 'exact': str(value)}
    if isinstance(value, dict):
        return {k: compact(v) for k, v in value.items()}
    if isinstance(value, list):
        return [compact(v) for v in value]
    return value


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, default=Path(__file__).with_suffix('.json'))
    args = parser.parse_args()
    require(not args.output.exists(), 'Use a new output path; evidence is immutable')
    f1, frozen = RESULTS / 'frozen-v1', RESULTS / 'frozen-v2'
    prepared, run = RESULTS / 'verification-20260920-runtime/fresh-prepared', RESULTS / 'verification-20260920-runtime/fresh-run'
    manifest, prepared_manifest = read(frozen / 'manifest.json'), read(prepared / 'prepared-manifest.json')
    protocol, prompts = read(frozen / 'protocol.json'), read(frozen / 'prompts.json')
    benchmark, saved_runs = read(frozen / 'benchmark.json'), read(run / 'rankings.json')
    saved_metrics, run_metadata = read(run / 'metrics.json'), read(run / 'run.json')
    initial_hashes = {}
    hash_checks = []
    def verify_hash(path, expected):
        actual = sha(path)
        require(actual == expected, f'hash mismatch: {path}')
        initial_hashes[str(path.relative_to(ROOT))] = actual
        hash_checks.append(str(path.relative_to(ROOT)))
    for rel, expected in manifest['sources'].items():
        verify_hash(ROOT / rel, expected)
    for rel, expected in manifest['frozen_files'].items():
        verify_hash(frozen / rel, expected)
    source_seal = hashlib.sha256(json.dumps(manifest['sources'], sort_keys=True).encode()).hexdigest()
    require(source_seal == manifest['code_sha256'], 'source map seal')
    require(prepared_manifest['manifest_sha256'] == sha(frozen / 'manifest.json'), 'prepared frozen link')
    require(read(prepared / 'provenance.json') == {'manifest_sha256': sha(frozen / 'manifest.json')}, 'provenance exact')
    memory_inputs, query_inputs = read(frozen / 'memory_inputs.json'), read(frozen / 'query_inputs.json')
    expected_files = {'provenance.json'} | {f"memories/{m['memory_id']}.json" for m in memory_inputs} | {
        f"queries/{q['query_id']}.json" for q in query_inputs}
    require(set(prepared_manifest['files']) == expected_files, 'prepared exact membership')
    for rel, expected in prepared_manifest['files'].items():
        verify_hash(prepared / rel, expected)
    ledger = [json.loads(line) for line in (prepared / 'progress.jsonl').read_text().splitlines()]
    require(len(ledger) == 35 and len({entry['file'] for entry in ledger}) == 35, 'ledger coverage')
    for entry in ledger:
        verify_hash(prepared / entry['file'], entry['sha256'])
    for rel, expected in run_metadata['outputs'].items():
        verify_hash(run / rel, expected)
    require(run_metadata['frozen_manifest_sha256'] == sha(frozen / 'manifest.json'), 'run frozen link')
    require(run_metadata['prepared_manifest_sha256'] == sha(prepared / 'prepared-manifest.json'), 'run prepared link')
    base_hash_checks = len(hash_checks)
    for rel, expected in read(f1 / 'manifest.json')['frozen_files'].items():
        verify_hash(f1 / rel, expected)
    require((f1 / 'prompts.json').read_bytes() == (frozen / 'prompts.json').read_bytes(), 'v1/v2 prompts identical')
    old_protocol = read(f1 / 'protocol.json')
    require('response_format' not in old_protocol['generation'] and
            protocol['generation']['response_format']['type'] == 'json_schema', 'v2 added JSON schema')
    protocol_changes = []
    def differences(a, b, path=''):
        if isinstance(a, dict) and isinstance(b, dict):
            for key in sorted(set(a) | set(b)):
                if key not in a or key not in b:
                    protocol_changes.append({'field': path + key, 'v1': a.get(key), 'v2': b.get(key)})
                else:
                    differences(a[key], b[key], path + key + '.')
        elif a != b:
            protocol_changes.append({'field': path.rstrip('.'), 'v1': a, 'v2': b})
    differences(old_protocol, protocol)
    require(len(benchmark['memories']) == 20 and len(benchmark['queries']) == 15, 'pilot size')
    require(memory_inputs == benchmark['memories'], 'memory inputs exactly source records')
    require(query_inputs == [{'query_id': q['query_id'], 'query': q['query']} for q in benchmark['queries']], 'query inputs exclude labels')
    require(all(set(m) == {'memory_id', 'text'} for m in memory_inputs), 'memory inputs no gold/opposite-side fields')
    categories = Counter(q['category'] for q in benchmark['queries'])
    require(len(categories) == 5 and set(categories.values()) == {3}, 'balanced categories')
    memories, queries = {}, {}
    vector_count = 0
    for kind, inputs, id_key, text_key, system in (
        ('memories', memory_inputs, 'memory_id', 'text', prompts['memory']),
        ('queries', query_inputs, 'query_id', 'query', prompts['query'])):
        for item in inputs:
            data = read(prepared / kind / (item[id_key] + '.json'))
            require(all(data[key] == value for key, value in item.items()), f'prepared input {item[id_key]}')
            labels = data['classification']
            require(labels['input_sha256'] == hashlib.sha256(item[text_key].encode()).hexdigest(), 'input SHA')
            require(labels['prompt_sha256'] == hashlib.sha256(system.encode()).hexdigest(), 'prompt SHA')
            require(labels['model'] == protocol['generation']['model'], 'generation model')
            descriptions = labels['classifications']
            raw = json.loads(labels['raw_response'])
            require(set(raw) == {'classifications'} and [s.strip() for s in raw['classifications']] == descriptions, 'raw labels match')
            require(len(descriptions) == len(set(descriptions)) == 3 and all(s.strip() for s in descriptions), 'three descriptions')
            vectors = data['classification_embeddings'] + (data['embeddings'] if kind == 'memories' else [data['embedding']])
            require(len(data['classification_embeddings']) == 3, 'three class vectors')
            for vector in vectors:
                require(len(vector) == 384 and all(math.isfinite(v) for v in vector) and any(vector), '384 finite nonzero coordinates')
                require(abs(math.sqrt(math.fsum(x*x for x in vector))-1) < 1e-5, 'L2 normalization')
                vector_count += 1
            if kind == 'memories':
                require(len(data['chunks']) == len(data['embeddings']), 'chunk/vector alignment')
                require(data['chunks'] == ['user: ' + data['text']], 'actual pilot each one complete chunk')
                memories[item[id_key]] = data
            else:
                require('category' not in data and 'relevant_memory_ids' not in data, 'prepared query has no labels')
                queries[item[id_key]] = data
    # Known-answer self-checks of this implementation, independent of HCR code.
    require(cosine([1,0],[0,1]) == 0 and cosine([1,0],[-1,0]) == -1, 'cosine oracle')
    require(measure({'a','b','c'}, ['x','b','y','a'], 3) == {'hit':1, 'recall':Fraction(1,3), 'mrr':Fraction(1,2)}, 'multi relevance oracle')
    require(measure({'a'}, ['a'], 1, error=True) == {'hit':0, 'recall':0, 'mrr':0}, 'error contributes zero oracle')
    tie_ids, tie_scores = fuse([['a','b'], ['b','a']])
    require(tie_ids == ['a','b'] and tie_scores['a'] == tie_scores['b'], 'RRF tied ordering oracle')
    require(fuse([['a'], []])[1]['a'] == Fraction(1,61), 'RRF absent branch oracle')
    indexed = {(r['mode'],r['query_id']):r for r in saved_runs}
    require(len(indexed) == len(saved_runs) == 45, '45 unique runs')
    require(set(indexed) == {(mode,qid) for mode in MODES for qid in queries}, 'all mode/query runs')
    cosine_count, candidate_count, context_count, rrf_count = 0, 0, 0, 0
    max_cosine_error = max_rrf_error = 0.0
    predicted = {}
    for qid, query in queries.items():
        branches = []
        for mode in ('semantic', 'classification'):
            scores = {}
            for mid, memory in memories.items():
                left = [query['embedding']] if mode == 'semantic' else query['classification_embeddings']
                right = memory['embeddings'] if mode == 'semantic' else memory['classification_embeddings']
                pair_scores = [cosine(a,b) for a in left for b in right]
                cosine_count += len(pair_scores)
                require(mode != 'classification' or len(pair_scores) == 9, 'nine cosine pairs per memory/query')
                score = max(pair_scores)
                if score >= protocol['search']['min_similarity']:
                    scores[mid] = score
            ids = rank(scores, 10)
            saved = indexed[(mode,qid)]
            require(saved['error'] is None, 'original run no errors')
            require([r['memory_id'] for r in saved['candidates']] == ids, f'candidate IDs/order {mode}/{qid}')
            for pos, result in enumerate(saved['candidates'], 1):
                require(result['rank'] == pos, 'contiguous candidate ranks')
                error = abs(result['score']-scores[result['memory_id']])
                require(error <= TOL_COSINE, f'cosine {mode}/{qid}/{result["memory_id"]}')
                max_cosine_error = max(max_cosine_error, error)
                candidate_count += 1
            require(saved['results'] == saved['candidates'][:5], 'top5 after memory-level top10')
            predicted[(mode,qid)] = ids[:5]
            branches.append(ids)
        ids, scores = fuse(branches)
        hybrid = indexed[('hybrid',qid)]
        require(hybrid['error'] is None and hybrid['results'] == hybrid['candidates'], 'hybrid result/candidate agreement')
        require([r['memory_id'] for r in hybrid['results']] == ids, f'hybrid IDs/order {qid}')
        for position, result in enumerate(hybrid['results'], 1):
            require(result['rank'] == position, 'hybrid ranks')
            error = abs(result['score']-float(scores[result['memory_id']]))
            require(error < 1e-15, 'RRF score')
            max_rrf_error = max(max_rrf_error, error)
            rrf_count += 1
        predicted[('hybrid',qid)] = ids
    for row in saved_runs:
        ids = [r['memory_id'] for r in row['results']]
        require(len(ids) == len(set(ids)), 'unique result memory IDs')
        require(row['context'] == [{'memory_id':mid, 'text':memories[mid]['text']} for mid in ids], 'original context matches IDs/text')
        context_count += len(ids)
    # Per-query, macro-average, per-category and full-set checks via Fraction.
    report = {}
    metric_count, max_metric_error = 0, 0.0
    def check_metrics(actual, reference, label):
        nonlocal metric_count, max_metric_error
        for k in map(str, KS):
            for metric, value in actual[k].items():
                delta = abs(float(value)-reference[k][metric])
                require(delta < TOL_METRICS, f'metric {label}/{k}/{metric}')
                metric_count += 1
                max_metric_error = max(max_metric_error,delta)
    for mode in MODES:
        mode_saved = saved_metrics['by_mode'][mode]
        per_query = []
        for query in benchmark['queries']:
            qid, gold = query['query_id'], set(query['relevant_memory_ids'])
            ids = predicted[(mode,qid)]
            metrics = {str(k):measure(gold,ids,k) for k in KS}
            saved = next(row for row in mode_saved['per_query'] if row['query_id']==qid)
            require(saved['category']==query['category'] and saved['relevant_memory_ids']==query['relevant_memory_ids'] and
                    saved['retrieved_memory_ids']==ids and saved['error'] is None, 'per query identity')
            check_metrics(metrics,saved['metrics'],f'{mode}/{qid}')
            per_query.append({'query_id':qid,'category':query['category'],'metrics':metrics})
        groups = {'overall':per_query, **{category:[row for row in per_query if row['category']==category] for category in categories}}
        aggregates = {}
        for group, rows in groups.items():
            metrics = {str(k):{metric:sum((row['metrics'][str(k)][metric] for row in rows),Fraction())/len(rows)
                              for metric in ('hit','recall','mrr')} for k in KS}
            saved = mode_saved['overall'] if group=='overall' else mode_saved['by_category'][group]
            require(saved['query_count']==len(rows) and saved['error_count']==0, 'denominator/errors')
            check_metrics(metrics,saved['metrics'],f'{mode}/{group}')
            aggregates[group]={'query_count':len(rows),'metrics':metrics}
        multi = []
        for query in benchmark['queries']:
            if query['category'] != 'multi_memory':
                continue
            gold=set(query['relevant_memory_ids'])
            multi.append({'query_id':query['query_id'],'relevant_count':len(gold),'at_k':{
                str(k):{'all_retrieved':gold<=set(predicted[(mode,query['query_id'])][:k]),'feasible':k>=len(gold)} for k in KS}})
        require(multi==mode_saved['multi_memory'], 'full-set/feasibility indicators')
        report[mode]={'aggregates':aggregates,'per_query':per_query,'multi_memory':multi}
    require(all(sha(ROOT/path)==value for path,value in initial_hashes.items()), 'inputs unchanged during checking')
    output={'status':'passed','created_at':datetime.now(timezone.utc).isoformat(), 'python':platform.python_version(),
            'checker_sha256':sha(Path(__file__)), 'scope':'stdlib only; no studied ranking/evaluation imports; no DB/models',
            'hash_checks_v2':base_hash_checks,'hash_checks_additional_v1':len(hash_checks)-base_hash_checks,
            'source_count':len(manifest['sources']),'prepared_count':35,'vector_count':vector_count,
            'contexts_verified':context_count, 'cosine_pairs_recomputed':cosine_count,
            'semantic_classification_candidates_checked':candidate_count, 'cosine_max_abs_delta':max_cosine_error,
            'cosine_tolerance':TOL_COSINE,'rrf_results_checked':rrf_count,'rrf_max_abs_delta':max_rrf_error,
            'metrics_checked':metric_count,'metrics_max_abs_delta':max_metric_error,'metrics_tolerance':TOL_METRICS,
            'prompt_history':{'v1_v2_identical':True,'sha256':sha(frozen/'prompts.json'),'protocol_changes':protocol_changes},
            'source_files_changed_between_v1_v2':[name for name,hash_value in manifest['sources'].items()
                if read(f1/'manifest.json')['sources'].get(name)!=hash_value],
            'metrics':compact(report), 'verified_hashes':initial_hashes}
    args.output.parent.mkdir(parents=True,exist_ok=True)
    with args.output.open('x',encoding='utf-8') as handle:
        json.dump(output,handle,ensure_ascii=False,indent=2,allow_nan=False)
        handle.write('\n')
    print(json.dumps({k:v for k,v in output.items() if k not in ('metrics','verified_hashes','prompt_history')},ensure_ascii=False,indent=2))
    print(f'Evidence: {args.output}')


if __name__=='__main__':
    main()
