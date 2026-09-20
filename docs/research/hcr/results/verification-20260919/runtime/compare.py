"""Evidence-only comparison of frozen original run against an independent repeat."""
import json
from pathlib import Path
import statistics
import sys

root = Path.cwd()
folder = Path(__file__).resolve().parent
kind = sys.argv[1]
read = lambda path: json.loads(path.read_text())
original_root = root / 'docs/research/hcr/results'
new_root = folder / ('cached-replay' if kind == 'cached' else 'fresh-run')
original = read(original_root / 'run-v2/rankings.json')
repeated = read(new_root / 'rankings.json')
old_map = {(row['mode'], row['query_id']): row for row in original}
new_map = {(row['mode'], row['query_id']): row for row in repeated}
assert old_map.keys() == new_map.keys()

def flatten_numbers(value):
    if isinstance(value, list):
        return [number for child in value for number in flatten_numbers(child)]
    return [float(value)]

def vector_difference(old, new):
    left, right = flatten_numbers(old), flatten_numbers(new)
    if len(left) != len(right):
        return {'same_shape': False, 'old_coordinates': len(left), 'new_coordinates': len(right)}
    deltas = [abs(a-b) for a,b in zip(left,right)]
    return {'same_shape': True, 'exactly_equal': left == right,
            'coordinates': len(left), 'changed_coordinates': sum(d != 0 for d in deltas),
            'max_absolute_delta': max(deltas, default=0)}

def leaf_differences(left, right, path=''):
    if left == right:
        return []
    if isinstance(left, dict) and isinstance(right, dict) and left.keys() == right.keys():
        return [entry for key in left for entry in leaf_differences(left[key],right[key],path+'/'+str(key))]
    return [{'path': path, 'original': left, 'repeat': right}]

per_query = []
for key in sorted(old_map):
    old, new = old_map[key], new_map[key]
    result_keys = lambda row, name: [(v['memory_id'],v['rank']) for v in row[name]]
    result = {'mode': key[0], 'query_id': key[1],
              'top5_ids_and_ranks_equal': result_keys(old,'results') == result_keys(new,'results'),
              'candidate_ids_and_ranks_equal': result_keys(old,'candidates') == result_keys(new,'candidates'),
              'top5_scores_exactly_equal': old['results'] == new['results'],
              'candidate_scores_exactly_equal': old['candidates'] == new['candidates'],
              'context_equal': old['context'] == new['context'],
              'errors_equal': old['error'] == new['error'],
              'original_elapsed_ms': old['elapsed_ms'], 'repeat_elapsed_ms': new['elapsed_ms']}
    if not result['top5_ids_and_ranks_equal']:
        result['original_results'] = old['results']
        result['repeat_results'] = new['results']
    if result['candidate_ids_and_ranks_equal']:
        result['max_absolute_score_delta'] = max((abs(a['score']-b['score']) for a,b in zip(old['candidates'],new['candidates'])),default=0)
    per_query.append(result)
original_metrics = read(original_root / 'run-v2/metrics.json')
repeated_metrics = read(new_root / 'metrics.json')
report = {'kind': kind, 'records': len(repeated), 'queries': len({r['query_id'] for r in repeated}),
          'modes': sorted({r['mode'] for r in repeated}),
          'run_status': read(new_root/'run.json')['status'], 'errors': sum(bool(r['error']) for r in repeated),
          'metrics_exactly_equal': original_metrics == repeated_metrics,
          'metric_differences': leaf_differences(original_metrics,repeated_metrics),
          'per_query': per_query,
          'timing_scope': read(new_root/'run.json')['timing'],
          'timing_ms': {mode: {'original_mean': statistics.mean(r['elapsed_ms'] for r in original if r['mode']==mode),
                              'repeat_mean': statistics.mean(r['elapsed_ms'] for r in repeated if r['mode']==mode)}
                        for mode in sorted({r['mode'] for r in repeated})}}
report['summary'] = {name: sum(r[name] for r in per_query) for name in (
    'top5_ids_and_ranks_equal','candidate_ids_and_ranks_equal','top5_scores_exactly_equal',
    'candidate_scores_exactly_equal','context_equal','errors_equal')}
if kind == 'fresh':
    representations = []
    for path in sorted((original_root/'prepared-v2/memories').glob('*.json')) + sorted((original_root/'prepared-v2/queries').glob('*.json')):
        relative = path.relative_to(original_root/'prepared-v2')
        old, new = read(path), read(folder/'fresh-prepared'/relative)
        record = {'file':str(relative),
                  'classifications_equal': old['classification']['classifications'] == new['classification']['classifications'],
                  'raw_response_equal': old['classification']['raw_response'] == new['classification']['raw_response'],
                  'classifications_original': old['classification']['classifications'],
                  'classifications_repeat': new['classification']['classifications'],
                  'classification_vectors':vector_difference(old['classification_embeddings'],new['classification_embeddings']),
                  'semantic_vectors': vector_difference(old.get('embeddings',old.get('embedding')),new.get('embeddings',new.get('embedding'))),
                  'original_generation_elapsed_ms':old['classification']['elapsed_ms'],
                  'repeat_generation_elapsed_ms':new['classification']['elapsed_ms'],
                  'repeat_generation_usage':new['classification']['usage']}
        representations.append(record)
    report['representation_comparison'] = representations
    report['representation_summary'] = {
        'objects': len(representations),
        'classifications_equal_objects': sum(r['classifications_equal'] for r in representations),
        'raw_response_equal_objects': sum(r['raw_response_equal'] for r in representations),
        'semantic_vectors_exactly_equal_objects': sum(r['semantic_vectors'].get('exactly_equal',False) for r in representations),
        'classification_vectors_exactly_equal_objects': sum(r['classification_vectors'].get('exactly_equal',False) for r in representations),
        'original_generation_seconds':sum(r['original_generation_elapsed_ms'] for r in representations)/1000,
        'repeat_generation_seconds':sum(r['repeat_generation_elapsed_ms'] for r in representations)/1000}
with (folder / (kind+'-comparison.json')).open('x') as file:
    json.dump(report,file,ensure_ascii=False,indent=2)
    file.write('\n')
print(json.dumps({k:v for k,v in report.items() if k not in ('per_query','representation_comparison','metric_differences')},ensure_ascii=False,indent=2))
