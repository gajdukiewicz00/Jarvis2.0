"""Read-only final checks and summary for the current HCR runtime verification."""
import hashlib
import json
from pathlib import Path
import sys
import psycopg

root=Path.cwd()
folder=Path(__file__).resolve().parent
sys.path.insert(0,str(root/'scripts/hcr'))
import run
read=lambda p:json.loads(p.read_text())
original=root/'docs/research/hcr/results'
frozen=original/'frozen-v2'
config,_=run.verify_frozen(frozen)
run.verify_prepared(frozen,original/'prepared-v2')
run.verify_prepared(frozen,folder/'fresh-prepared')
benchmark=read(frozen/'benchmark.json')
corpus={m['memory_id']:m['text'] for m in benchmark['memories']}
checks={}
for name,path in [('original',original/'run-v2'),('cached',folder/'cached-replay'),('fresh',folder/'fresh-run')]:
    for filename,expected in read(path/'run.json')['outputs'].items():
        assert run.digest(path/filename)==expected
    rankings=read(path/'rankings.json')
    assert len(rankings)==45
    assert len({(r['query_id'],r['mode']) for r in rankings})==45
    count=0
    for row in rankings:
        assert row['error'] is None
        assert [r['memory_id'] for r in row['results']]==[r['memory_id'] for r in row['context']]
        assert all(corpus[r['memory_id']]==r['text'] for r in row['context'])
        assert len({r['memory_id'] for r in row['results']})==len(row['results'])
        count+=len(row['context'])
    checks[name]={'rows':len(rankings),'errors':0,'context_entries_verified':count,'schema':read(path/'run.json')['schema']}
prepared_stdout=(folder/'08-fresh-prepare.stdout.txt').read_text().splitlines()
assert sum(line.startswith('Prepared ') for line in prepared_stdout)==35
assert not any(line.startswith('Cached ') for line in prepared_stdout)
assert not list((folder/'fresh-prepared').glob('diagnostics/*.json'))
counts={}
with psycopg.connect(config['database']['dsn']) as db:
    for label,schema in [(k,checks[k]['schema']) for k in ('cached','fresh')]+[('smoke',read(folder/'smoke.json')['schema'])]:
        from psycopg import sql
        values={table:db.execute(sql.SQL('SELECT COUNT(*) FROM {}.{}').format(sql.Identifier(schema),sql.Identifier(table))).fetchone()[0] for table in ('conversation_message','hcr_memory','memory_chunk','hcr_classification')}
        expected=2 if label=='smoke' else 20
        assert values=={'conversation_message':expected,'hcr_memory':expected,'memory_chunk':expected,'hcr_classification':3*expected},values
        counts[label]={'schema':schema,'table_counts':values}
        recovered=db.execute(sql.SQL('SELECT m.memory_id,c.content FROM {}.hcr_memory m JOIN {}.conversation_message c ON c.id=m.source_message_id').format(sql.Identifier(schema),sql.Identifier(schema))).fetchall()
        expected_corpus={m['memory_id']:m['text'] for m in read(folder/'smoke.json')['memories']} if label=='smoke' else corpus
        assert dict(recovered)==expected_corpus
cached=read(folder/'cached-comparison.json');fresh=read(folder/'fresh-comparison.json')
assert cached['metrics_exactly_equal'] and all(n==45 for n in cached['summary'].values())
mode_comparisons={mode:{field:sum(r[field] for r in fresh['per_query'] if r['mode']==mode) for field in ('top5_ids_and_ranks_equal','candidate_ids_and_ranks_equal','top5_scores_exactly_equal','candidate_scores_exactly_equal','context_equal')} for mode in ('semantic','classification','hybrid')}
report={
    'status':'all_authorized_runtime_checks_completed',
    'old_frozen_sources_inputs_prepared_and_run_checksums_still_match':True,
    'prototype_source_changes':False,
    'initial_issue':{'symptom':'Connection refused at 127.0.0.1:15432','cause':'Existing experimental container jarvis-hcr-pgvector was exited','action':'Verified experiment label and frozen image digest; docker start; pg_isready passed','new_container_created':False},
    'environment':{k:read(folder/'environment.json')[k] for k in ('python_version','packages_match_frozen','generator_parameters_match_frozen','generator_template_matches_frozen')},
    'java_dependencies':read(folder/'java-dependency-integrity.json'),
    'setup':read(folder/'01d-setup.command.json'),
    'tests':read(folder/'test-counts-and-recompute.json'),
    'system_python_recompute':read(folder/'system-python-recompute-differences.json'),
    'cached_replay':{'records':45,'errors':0,'exactly_equal_ids_order_scores_context_and_metrics':True,'comparison_file':'cached-comparison.json'},
    'smoke':{'status':read(folder/'smoke.json')['status'],'elapsed_seconds':read(folder/'smoke.json')['elapsed_seconds'],'semantic_classification_hybrid_top1':'smoke01','context_matches_original':True},
    'fresh':{'full_prepare_attempts':1,'prepared_objects':35,'persisted_cache_hits':0,'generation_diagnostics':0,'records':45,'errors':0,'prepare_wall_seconds':read(folder/'08-fresh-prepare.command.json')['elapsed_seconds'],'representations':fresh['representation_summary'],'mode_comparisons':mode_comparisons,'comparison_file':'fresh-comparison.json'},
    'checks':checks,'database_counts_and_original_texts':counts,
    'metrics':{mode:{'original':read(original/'run-v2/metrics.json')['by_mode'][mode]['overall']['metrics'],'fresh':read(folder/'fresh-run/metrics.json')['by_mode'][mode]['overall']['metrics']} for mode in ('semantic','classification','hybrid')},
    'missing_required_dependencies':[],
    'blockers':[],
    'limitations':[
        'Research adapter only: actual production chunking, embedding, LlmClient components; no live HTTP/Spring memory API verification.',
        'Exactly one complete regeneration. No prompt/model/parameter/gold changes or run selection.',
        'Temperature zero is not bitwise deterministic: 26/35 classification arrays changed; semantic vectors match all35 objects.',
        'Cached SQL/RRF timing excludes generation, embedding, insertion, context recovery. Not a latency benchmark.',
        'Setup was tested on existing dependency caches; no clean-machine installation claim.',
        'System Python3.12 recompute differs in one aggregate by1.11e-16; frozen Python3.10 exact.',
        'Shared experimental DB/model ownership was handed to root after fresh evaluation for final short-demo verification.'
    ]
}
with (folder/'verification-summary.json').open('x') as output:
    json.dump(report,output,ensure_ascii=False,indent=2);output.write('\n')
print(json.dumps({'status':report['status'],'checks':checks,'database_counts':counts,'fresh':report['fresh']},ensure_ascii=False,indent=2))
