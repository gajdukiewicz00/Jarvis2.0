"""NFR03/05/07 checks using real persisted model vectors and PostgreSQL.

Uses separate synthetic namespaces; never mutates pilot/main or their exports.
Walkthrough is timed for the agent, not a human usability study.
"""
import json
from pathlib import Path
import time

from .cli import DEFAULT_DATA, DEFAULT_WORK, open_store, export_rows
from .core import Forbidden, InvalidData, PROTOCOL_PATH, Representations, read_json, write_json
from .engine import SearchEngine


def main():
    config = read_json(PROTOCOL_PATH)
    data = read_json(DEFAULT_DATA / 'pilot.json')
    stores = [open_store(name, config, create=True) for name in ('checks_a', 'checks_b')]
    provider = Representations(config)
    output = DEFAULT_WORK.parent / 'evidence/runtime-checks.json'
    if output.exists():
        raise InvalidData('Runtime evidence exists; do not silently overwrite it')
    try:
        for store, source in zip(stores, data['memories'][:2]):
            record = dict(source, memory_id='shared-id', namespace=store.namespace)
            representation = read_json(DEFAULT_WORK / 'pilot/memories' / (source['memory_id'] + '.json'))
            store.import_records([record]); store.index_record('shared-id', representation)
            store.cache_put('shared-query-key', 'query', {'owner': store.namespace})
            store.cache_put('shared-result-key', 'result', {'owner': store.namespace})
        a, b = stores
        query = data['queries'][0]
        rep = read_json(DEFAULT_WORK / 'pilot/queries' / (query['query_id'] + '.json'))
        checks = []
        for i in range(20):
            store, other = (a,b) if i % 2 == 0 else (b,a)
            operation = ['semantic','classification','hybrid','evidence','delete','query_cache','result_cache'][i % 7]
            try:
                if operation in ('semantic','classification','hybrid'):
                    store.retrieve(query['query'], operation, rep, namespace=other.namespace)
                elif operation == 'evidence':store.evidence('shared-id', namespace=other.namespace)
                elif operation == 'delete':store.delete('shared-id', namespace=other.namespace)
                else:store.cache_get('shared-query-key' if operation == 'query_cache' else 'shared-result-key',
                                     'query' if operation == 'query_cache' else 'result', namespace=other.namespace)
                checks.append({'case': i+1, 'operation': operation, 'status': 'FAIL'})
            except Forbidden:
                checks.append({'case': i+1, 'operation': operation, 'status': 'PASS', 'result':'forbidden'})
        assert all(c['status']=='PASS' for c in checks)
        assert a.cache_get('shared-query-key','query') == {'owner':'checks_a'}
        assert b.cache_get('shared-query-key','query') == {'owner':'checks_b'}
        assert a.evidence('shared-id')['text'] != b.evidence('shared-id')['text']
        a.freeze_snapshot('deletion-verification', 'runtime-check')
        deletion = a.delete('shared-id')
        remaining = {table: a.connection.execute(f'SELECT count(*) FROM {table}').fetchone()[0]
                     for table in ('conversation_message','hcr_memory','memory_chunk','hcr_classification','study_record','study_cache')}
        searches = {mode: a.retrieve(query['query'], mode, rep)['hits'] for mode in ('semantic','classification','hybrid')}
        try:
            a.check_snapshot('deletion-verification','runtime-check')
            invalidated = False
        except InvalidData:
            invalidated = True
        assert deletion['status']=='deleted' and deletion['elapsed_ms']<=5000
        assert not any(remaining.values()) and not any(searches.values()) and invalidated
        write_json(output, {'isolation_checks':checks, 'negative_checks':20, 'leaks':0,
                            'same_id_in_two_namespaces':'distinct originals and caches verified',
                            'models':'real frozen pilot E5 vectors and Ollama descriptions',
                            'deletion':deletion, 'remaining_rows':remaining, 'post_delete_searches':searches,
                            'snapshot_invalidated':invalidated})
    finally:
        for store in stores:store.close()
        provider.close()

    # A fresh three-source workflow, including actual generation and embedding.
    start = time.monotonic()
    store = open_store('walkthrough',config,create=True)
    provider = Representations(config)
    try:
        sources = [dict(row,namespace='walkthrough') for row in data['memories'][:3]]
        imported = store.import_records(sources)
        for row in sources:
            store.index_record(row['memory_id'],provider.memory(row['text']))
        engine = SearchEngine(store,provider)
        result = engine.search('Who must approve the Velatrix checklist before the public launch?', 'hybrid', fresh=True)
        export_path = DEFAULT_WORK.parent / 'evidence/walkthrough-export.json'
        write_json(export_path, result)
        elapsed = time.monotonic() - start
        write_json(DEFAULT_WORK.parent/'evidence/walkthrough.json',
                   {'executor':'AI coding agent; no human participant', 'measurement':'time.monotonic wall time',
                    'scope':'after environment setup: import three sources, actual model indexing, fresh Hybrid query, JSON export',
                    'elapsed_seconds':elapsed,'target_seconds':300,'target_met':elapsed<=300,
                    'import':imported,'search_status':result['status'],'output':str(export_path.relative_to(DEFAULT_WORK.parent))})
        assert result['status']=='success'
    finally:
        provider.close();store.close()
    print('PASS: 20 namespace denials, cascade deletion, snapshot invalidation and real-model walkthrough')


if __name__ == '__main__':
    main()
