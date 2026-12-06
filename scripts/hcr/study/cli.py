"""Repeatable research interface extending scripts/hcr; real models and PostgreSQL."""
import argparse
import csv
import hashlib
import importlib.metadata
import json
import os
from pathlib import Path
import platform
import subprocess
import time
import uuid

from .core import (InvalidData, MODES, PROTOCOL_PATH, Representations, digest,
                   now, read_json, validate_query_representation, write_json)
from .dataset import generate, validate
from .engine import SearchEngine
from .local_setup import ROOT, RUNTIME
from .statistics import percentile, quality, summarize
from .store import StudyStore

DEFAULT_DATA = ROOT / 'docs/research/hcr/study-v3/data'
DEFAULT_WORK = ROOT / 'docs/research/hcr/study-v3/runs'


def open_store(namespace, config, create=False):
    runtime = read_json(RUNTIME) if RUNTIME.exists() else {}
    dsn = os.environ.get('HCR_STUDY_DSN') or runtime.get('dsn')
    token = os.environ.get('HCR_NAMESPACE_TOKEN') or runtime.get('tokens', {}).get(namespace)
    if not dsn or not token:
        raise InvalidData('Set HCR_STUDY_DSN and HCR_NAMESPACE_TOKEN, or run local_setup')
    return StudyStore(dsn, namespace, token, config, create=create)


def source_hashes():
    files = [ROOT / 'scripts/hcr/study' / name for name in
             ('__init__.py','core.py','dataset.py','engine.py','store.py','statistics.py','cli.py','local_setup.py','schema.sql')]
    files += [PROTOCOL_PATH] + [ROOT / 'scripts/hcr' / x for x in ('adapter.py','classification.py','ranking.py','schema.sql','JarvisBridge.java')]
    files += [ROOT / p for p in ('apps/memory-service/src/main/java/org/jarvis/memory/service/ChunkingService.java',
                                 'apps/llm-service/src/main/java/org/jarvis/llm/client/LlmClient.java',
                                 'apps/embedding-service-py/app/embedder.py')]
    return {str(p.relative_to(ROOT)): hashlib.sha256(p.read_bytes()).hexdigest() for p in sorted(files) if p.is_file()}


def environment(store):
    packages = {}
    for package in ('torch','transformers','sentence-transformers','numpy','psycopg','pytest','huggingface-hub'):
        try:
            packages[package] = importlib.metadata.version(package)
        except importlib.metadata.PackageNotFoundError:
            packages[package] = 'not installed in this interpreter'
    def command(args):
        try:
            return subprocess.check_output(args, text=True, stderr=subprocess.STDOUT).strip()
        except Exception:
            return 'unavailable'
    return {'at': now(), 'platform': platform.platform(), 'python': platform.python_version(),
            'cpu': command(['lscpu']), 'gpu': command(['nvidia-smi','--query-gpu=name,memory.total,driver_version','--format=csv,noheader']),
            'java': command(['java','-version']), 'packages': packages,
            'postgresql': store.connection.execute('SELECT version()').fetchone()[0],
            'pgvector': store.connection.execute("SELECT extversion FROM pg_extension WHERE extname='vector'").fetchone()[0],
            'network': 'all generation and DB connections use loopback; embedding weights cached locally',
            'concurrency': 1, 'provider_billing': 'local unpaid inference; electricity cost not measured',
            'commit': command(['git','rev-parse','HEAD']), 'branch': command(['git','branch','--show-current'])}


def db_fingerprint(store):
    store.authorize()
    rows = {}
    for table, columns, order in [
        ('conversation_message','id::text,user_id,session_id,role,content','id'),
        ('hcr_memory','memory_id,source_message_id::text','memory_id'),
        ('memory_chunk','id::text,study_memory_id,source_message_ids::text,chunk_text,embedding::text','id'),
        ('hcr_classification','memory_id,classification_index,description,embedding::text','memory_id,classification_index'),
        ('study_record','memory_id,scenario_id,input_hash,config_hash,state,representation','memory_id')]:
        rows[table] = store.connection.execute(f'SELECT {columns} FROM {table} ORDER BY {order}').fetchall()
    return digest(rows)


def index(store, provider, work):
    work.mkdir(parents=True, exist_ok=True)
    counts = {'ready': 0, 'errors': 0, 'reused': 0}
    for i, record in enumerate(store.records()):
        path = work / 'memories' / (record['memory_id'] + '.json')
        if record['state'] == 'ready' and record['config_hash'] == store.config_hash:
            representation = store.evidence(record['memory_id'])['representation']
            if path.exists() and read_json(path) != representation:
                raise InvalidData('Memory artifact differs from DB; refusing silent overwrite')
            if not path.exists():
                write_json(path, representation)
            counts['reused'] += 1
            continue
        try:
            representation = provider.memory(record['text'])
            store.index_record(record['memory_id'], representation)
            write_json(path, representation)
            counts['ready'] += 1
        except Exception as error:
            failure = {'status': 'error', 'memory_id': record['memory_id'], 'config_hash': store.config_hash,
                       'error_type': getattr(error, 'code', type(error).__name__), 'at': now(),
                       'attempts': getattr(error, 'attempts', [])}
            store.mark_error(record['memory_id'], failure)
            write_json(path, failure)
            counts['errors'] += 1
        print(f"Index {i + 1}: {record['memory_id']} {counts}", flush=True)
    write_json(work / 'index-summary.json', counts)
    return counts


def prepare_queries(data, provider, work):
    failures = []
    for i, query in enumerate(data['queries']):
        path = work / 'queries' / (query['query_id'] + '.json')
        if path.exists():
            existing = read_json(path)
            if existing.get('status') == 'ready':
                validate_query_representation(existing, query['query'], 'hybrid', provider.config_hash)
                continue
        try:
            # Only the question string crosses the provider boundary. Never gold/rationales.
            representation = provider.query(query['query'], 'hybrid')
        except Exception as error:
            representation = {'status': 'query_error', 'input_hash': digest(query['query']), 'config_hash': provider.config_hash,
                              'error_type': getattr(error, 'code', type(error).__name__), 'at': now(),
                              'attempts': getattr(error, 'attempts', [])}
            try:
                representation['semantic'] = provider.query(query['query'], 'semantic')
            except Exception as semantic_error:
                representation['semantic_error_type'] = getattr(semantic_error, 'code', type(semantic_error).__name__)
            failures.append(query['query_id'])
        write_json(path, representation)
        print(f"Prepare query {i + 1}/{len(data['queries'])}: {representation['status']}", flush=True)
    return failures


def freeze(data, store, work):
    manifest_path = work / 'frozen-manifest.json'
    if manifest_path.exists():
        raise InvalidData('Manifest already frozen; it cannot be overwritten')
    validate(data, store.namespace == 'pilot')
    store.ready()
    if len(store.records()) != len(data['memories']):
        raise InvalidData('DB source count differs from frozen corpus')
    for record in data['memories']:
        evidence = store.evidence(record['memory_id'])
        if record['text'] != evidence['text'] or record['scenario_id'] != evidence['scenario_id']:
            raise InvalidData('DB source differs from dataset')
    artifacts = {}
    for kind, records, key in [('memories', data['memories'], 'memory_id'), ('queries', data['queries'], 'query_id')]:
        for record in records:
            path = work / kind / (record[key] + '.json')
            representation = read_json(path)
            allowed = ('ready', 'query_error') if kind == 'queries' else ('ready',)
            if representation.get('status') not in allowed or representation.get('config_hash') != store.config_hash:
                raise InvalidData('Cannot freeze incomplete or mismatched representations: ' + record[key])
            if kind == 'queries':
                if representation['status'] == 'ready':
                    validate_query_representation(representation, record['query'], 'hybrid', store.config_hash)
                elif representation.get('input_hash') != digest(record['query']):
                    raise InvalidData('Failed query artifact input mismatch')
                elif 'semantic' in representation:
                    validate_query_representation(representation['semantic'], record['query'], 'semantic', store.config_hash)
            elif representation != store.evidence(record[key])['representation']:
                raise InvalidData('Memory artifact differs from active DB')
            artifacts[str(path.relative_to(work))] = hashlib.sha256(path.read_bytes()).hexdigest()
    manifest = {'version': 3, 'frozen_at': now(), 'snapshot_id': 'freeze-' + uuid.uuid4().hex,
                'namespace': store.namespace, 'dataset_hash': digest(data), 'config': store.config,
                'config_hash': store.config_hash, 'artifact_sha256': artifacts,
                'source_sha256': source_hashes(), 'db_fingerprint': db_fingerprint(store),
                'environment': environment(store), 'human_review': 'pending',
                'evaluation_status': 'frozen before first quality calculation',
                'primary_targets': {'absolute_recall_gain': 0.10, 'multi_memory_complete': 'at least 10 of 15'}}
    store.freeze_snapshot(manifest['snapshot_id'], digest(manifest))
    write_json(manifest_path, manifest)
    return manifest


def preflight(data, store, work):
    errors = []
    manifest = read_json(work / 'frozen-manifest.json')
    try:
        validate(data, store.namespace == 'pilot')
        store.ready()
        store.check_snapshot(manifest['snapshot_id'], digest(manifest))
    except Exception as error:
        errors.append(str(error))
    for field, actual in [('dataset_hash', digest(data)), ('config_hash', store.config_hash),
                          ('source_sha256', source_hashes()), ('db_fingerprint', db_fingerprint(store))]:
        if manifest[field] != actual:
            errors.append(field + ' mismatch')
    for path, expected in manifest['artifact_sha256'].items():
        target = work / path
        if not target.is_file() or hashlib.sha256(target.read_bytes()).hexdigest() != expected:
            errors.append('artifact mismatch: ' + path)
    if errors:
        raise InvalidData('Comparison blocked: ' + '; '.join(errors))
    return manifest


def export_rows(path, rows):
    write_json(path.with_suffix('.json'), rows)
    fields = ['run_id','query_id','scenario_id','category','mode','namespace','gold_ids','retrieved_ids',
              'status','error_type','elapsed_ms','cache_status','config_hash','metrics','hits','branch_candidates','query_descriptions','query_provenance']
    with path.with_suffix('.csv').open('w', newline='') as stream:
        writer = csv.DictWriter(stream, fieldnames=fields, extrasaction='ignore')
        writer.writeheader()
        for row in rows:
            writer.writerow({k: json.dumps(v, ensure_ascii=False) if isinstance(v, (dict,list)) else v for k,v in row.items() if k in fields})


def evaluate(data, store, provider, work, name='main', repetitions=1):
    manifest = preflight(data, store, work)
    run_id = name + '-' + uuid.uuid4().hex
    output = work / run_id
    output.mkdir()
    engine = SearchEngine(store, provider)
    all_runs = []
    for repetition in range(repetitions):
        rows = []
        for query in data['queries']:
            representation = read_json(work / 'queries' / (query['query_id'] + '.json'))
            for mode in MODES:
                result = engine.search(query['query'], mode, frozen=representation)
                ids = [r['memory_id'] for r in result['hits']]
                rows.append(dict(result, run_id=run_id, repetition=repetition + 1, query_id=query['query_id'],
                                 scenario_id=query['scenario_id'], category=query['category'], gold_ids=query['gold_ids'],
                                 retrieved_ids=ids, metrics=quality(query['gold_ids'], ids, result['status'] != 'success')))
        export_rows(output / f'queries-{repetition + 1}', rows)
        all_runs.append(rows)
    summary = summarize(all_runs[0], infer=store.namespace == 'main')
    write_json(output / 'summary.json', summary)
    stable = lambda rows: [(r['query_id'],r['mode'],r['status'],r['retrieved_ids'],[(h['rank'],h['score']) for h in r['hits']],r['metrics']) for r in rows]
    repeatability = all(stable(all_runs[0]) == stable(rows) for rows in all_runs[1:])
    receipt = {'run_id': run_id, 'at': now(), 'frozen_manifest_hash': digest(manifest),
               'query_mode_records_per_repeat': len(all_runs[0]), 'repetitions': repetitions,
               'exact_cached_repeatability': repeatability, 'elapsed_scope': 'frozen query representations + exact SQL + source resolution + cache write',
               'source_integrity': all(len(r['retrieved_ids']) == len(set(r['retrieved_ids'])) and all(h['text'] for h in r['hits']) for r in all_runs[0]),
               'human_review': 'pending; quality conclusions preliminary'}
    write_json(output / 'run.json', receipt)
    print(json.dumps({'output': str(output), 'summary': summary}, indent=2), flush=True)
    return output


def latency(data, store, provider, work):
    preflight(data, store, work)
    if store.namespace != 'main':
        raise InvalidData('Full NFR01 measurement requires the 100-question main set')
    output = work / ('latency-' + uuid.uuid4().hex)
    output.mkdir()
    # Warm model weights once. No prepared question/result cache is used below.
    provider.adapter.embed(['Synthetic warm-up probe unrelated to evaluation questions'], 'query')
    engine = SearchEngine(store, provider)
    rows = []
    with (output / 'queries.jsonl').open('x') as stream:
        for repetition in range(3):
            for i, query in enumerate(data['queries']):
                # Rotate mode order by query/repetition to reduce order confounding.
                shift = (i + repetition) % 3
                for mode in MODES[shift:] + MODES[:shift]:
                    result = engine.search(query['query'], mode, fresh=True)
                    row = dict(result, repetition=repetition + 1, query_id=query['query_id'],
                               scenario_id=query['scenario_id'], category=query['category'], gold_ids=query['gold_ids'],
                               run_id=output.name, retrieved_ids=[h['memory_id'] for h in result['hits']])
                    row['metrics'] = quality(query['gold_ids'],row['retrieved_ids'],row['status'] != 'success')
                    stream.write(json.dumps(row) + '\n'); stream.flush()
                    rows.append(row)
                print(f'Fresh latency repetition {repetition + 1}: {i + 1}/100', flush=True)
    export_rows(output / 'queries', rows)
    summary = {'environment': environment(store), 'scope': 'end-to-end, fresh generation/embedding/SQL/source resolution; warm model weights, query/result caches bypassed', 'modes': {}}
    for mode in MODES:
        measured = [r for r in rows if r['mode'] == mode]
        times = [r['elapsed_ms'] / 1000 for r in measured]
        summary['modes'][mode] = {'attempts': len(measured), 'successes': sum(r['status']=='success' for r in measured),
                                  'failures': sum(r['status']!='success' for r in measured), 'p50_seconds': percentile(times, .5),
                                  'p95_seconds': percentile(times, .95), 'maximum_seconds': max(times),
                                  'p95_target_met': percentile(times, .95) <= 15,
                                  'quality_including_failures': summarize(measured, infer=False)[mode]['all']}
    write_json(output / 'summary.json', summary)
    print(json.dumps(summary, indent=2), flush=True)
    return output


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('command', choices=['data','import','index','prepare','freeze','evaluate','rerun','latency','search','evidence','delete','export'])
    parser.add_argument('--namespace', default='pilot')
    parser.add_argument('--data-dir', type=Path, default=DEFAULT_DATA)
    parser.add_argument('--work-dir', type=Path, default=DEFAULT_WORK)
    parser.add_argument('--query')
    parser.add_argument('--mode', choices=[*MODES,'fusion'], default='hybrid')
    parser.add_argument('--memory-id')
    parser.add_argument('--fresh', action='store_true')
    parser.add_argument('--output', type=Path)
    args = parser.parse_args(argv)
    if args.command == 'data':
        generate(args.data_dir)
        print('Synthetic pilot/main datasets and human review sheets generated and validated')
        return
    config = read_json(PROTOCOL_PATH)
    work = args.work_dir / args.namespace
    work.mkdir(parents=True, exist_ok=True)
    store = open_store(args.namespace, config, create=args.command == 'import')
    provider = Representations(config)
    try:
        data = read_json(args.data_dir / (args.namespace + '.json')) if args.command in ('import','prepare','freeze','evaluate','rerun','latency') else None
        if data:
            validate(data, args.namespace == 'pilot')
        result = None
        if args.command == 'import':
            result = store.import_records(data['memories'])
        elif args.command == 'index':
            result = index(store, provider, work)
        elif args.command == 'prepare':
            result = {'failed_queries': prepare_queries(data, provider, work)}
        elif args.command == 'freeze':
            result = freeze(data, store, work)
        elif args.command in ('evaluate','rerun'):
            evaluate(data, store, provider, work, name=args.command, repetitions=3 if args.command == 'rerun' else 1)
        elif args.command == 'latency':
            latency(data, store, provider, work)
        elif args.command == 'search':
            result = SearchEngine(store, provider).search(args.query, args.mode, fresh=args.fresh)
        elif args.command == 'evidence':
            result = store.evidence(args.memory_id)
        elif args.command == 'delete':
            result = store.delete(args.memory_id)
        elif args.command == 'export':
            if not args.output:
                raise InvalidData('--output required')
            result = {'namespace': args.namespace, 'sources': [store.evidence(r['memory_id']) for r in store.records()]}
            write_json(args.output, result)
            result = {'exported': len(result['sources']), 'output': str(args.output)}
        if result is not None:
            print(json.dumps(result, indent=2, ensure_ascii=False), flush=True)
            if isinstance(result, dict) and (result.get('errors') or result.get('failed_queries')):
                raise SystemExit(1)
    finally:
        provider.close()
        store.close()


if __name__ == '__main__':
    main()
