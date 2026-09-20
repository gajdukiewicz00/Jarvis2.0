"""Read-only final invariants and evidence index for the verification run."""
import hashlib
import json
from pathlib import Path
import sys
import psycopg

root = Path.cwd()
folder = Path(__file__).resolve().parent
sys.path.insert(0, str(root/'scripts/hcr'))
import run
frozen = root/'docs/research/hcr/results/frozen-v2'
original_root = root/'docs/research/hcr/results'
config, _ = run.verify_frozen(frozen)
run.verify_prepared(frozen, original_root/'prepared-v2')
run.verify_prepared(frozen, folder/'fresh-prepared')
read = lambda path: json.loads(path.read_text())
for result_folder in (original_root/'run-v2',folder/'cached-replay',folder/'fresh-run'):
    for name, expected in read(result_folder/'run.json')['outputs'].items():
        assert run.digest(result_folder/name) == expected
benchmark = read(frozen/'benchmark.json')
corpus = {m['memory_id']:m['text'] for m in benchmark['memories']}
for run_name in ('cached-replay','fresh-run'):
    rankings = read(folder/run_name/'rankings.json')
    assert len(rankings)==45
    assert len({(r['query_id'],r['mode']) for r in rankings})==45
    for row in rankings:
        assert row['error'] is None
        assert [r['memory_id'] for r in row['results']] == [r['memory_id'] for r in row['context']]
        assert all(corpus[r['memory_id']]==r['text'] for r in row['context'])
stdout = (folder/'08-fresh-prepare.stdout.txt').read_text().splitlines()
assert sum(s.startswith('Prepared ') for s in stdout)==35
assert not any(s.startswith('Cached ') for s in stdout)
assert not list((folder/'fresh-prepared').glob('diagnostics/*.json'))
with psycopg.connect(config['database']['dsn']) as db:
    counts={table:db.execute('SELECT COUNT(*) FROM hcr_verify20260919_fresh.'+table).fetchone()[0]
            for table in ('conversation_message','hcr_memory','memory_chunk','hcr_classification')}
assert counts=={'conversation_message':20,'hcr_memory':20,'memory_chunk':20,'hcr_classification':60}
cached, fresh = read(folder/'cached-comparison.json'),read(folder/'fresh-comparison.json')
overall={}
for mode in ('semantic','classification','hybrid'):
    overall[mode]={'original':read(original_root/'run-v2/metrics.json')['by_mode'][mode]['overall']['metrics'],
                   'fresh':read(folder/'fresh-run/metrics.json')['by_mode'][mode]['overall']['metrics']}
mode_comparisons={mode: {field:sum(r[field] for r in fresh['per_query'] if r['mode']==mode)
    for field in ('top5_ids_and_ranks_equal','candidate_ids_and_ranks_equal','top5_scores_exactly_equal','candidate_scores_exactly_equal','context_equal')}
    for mode in ('semantic','classification','hybrid')}
report = {
 'status':'all_authorized_verification_steps_completed',
 'original_frozen_sources_inputs_prepared_and_run_checksums_still_match':True,
 'prototype_source_changes':False,
 'environment_matches_original':{k:read(folder/'environment.json')[k] for k in
    ('packages_match_frozen','generator_parameters_match_frozen','generator_template_matches_frozen')},
 'tests':read(folder/'test-counts-and-recompute.json'),
 'cached_replay':{'records':45,'errors':0,'exactly_equal_ids_order_scores_context_and_metrics':True},
 'smoke':{'status':read(folder/'smoke.json')['status'],'schema':'hcr_verify20260919_smoke','elapsed_seconds':read(folder/'smoke.json')['elapsed_seconds']},
 'fresh':{'full_prepare_attempts':1,'prepared_objects':35,'persisted_cache_hits':0,'generation_diagnostics':0,
          'records':45,'errors':0,'schema':'hcr_verify20260919_fresh','database_counts':counts,
          'representations':fresh['representation_summary'],'mode_comparisons':mode_comparisons},
 'overall_metrics_original_and_fresh':overall,
 'context_integrity':{'cached_context_entries_verified':225,'fresh_context_entries_verified':225},
 'limitations':[
    'One independent full regeneration only; no selection of a better run or parameter/data changes.',
    'Unchanged frozen parameters do not imply identical generation; descriptions changed for21/35 objects in this one repeat.',
    'System Python3.12.3 recomputation differs at one floating aggregate by1.11e-16; frozen Python3.10.20 matches exactly.',
    'Timing is auxiliary and smoke warmed generation before fresh prepare; these are not controlled latency measurements.',
    'The initial verification recorder had a cwd typo before subprocess launch; corrected01b passed. This was not a prototype failure.'
 ]}
with (folder/'verification-summary.json').open('x') as out:
    json.dump(report,out,indent=2,ensure_ascii=False);out.write('\n')
print(json.dumps({'status':report['status'],'fresh':report['fresh'],'old_checksums_match':True},indent=2))
