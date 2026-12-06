"""Restore frozen real-model artifacts into an empty isolated DB and verify their hashes.

No model calls, no replacement embeddings, no data/schema deletion. A replay is
not a new independent experiment. Changed existing source IDs are rejected.
"""
import argparse
import hashlib

from .cli import DEFAULT_DATA, DEFAULT_WORK, open_store, preflight, source_hashes
from .core import InvalidData, digest, read_json


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--namespace',choices=['pilot','main'],default='main')
    args = parser.parse_args(argv)
    work = DEFAULT_WORK / args.namespace
    data = read_json(DEFAULT_DATA / (args.namespace + '.json'))
    manifest = read_json(work / 'frozen-manifest.json')
    if manifest['dataset_hash'] != digest(data) or manifest['source_sha256'] != source_hashes():
        raise InvalidData('Frozen data/source hashes differ; refusing to restore')
    for path, expected in manifest['artifact_sha256'].items():
        if hashlib.sha256((work/path).read_bytes()).hexdigest() != expected:
            raise InvalidData('Frozen artifact hash mismatch: ' + path)
    store = open_store(args.namespace,manifest['config'],create=True)
    try:
        store.import_records(data['memories'])
        for record in store.records():
            rep = read_json(work/'memories'/(record['memory_id']+'.json'))
            existing = store.evidence(record['memory_id'])
            if existing['state'] == 'ready' and existing['representation'] == rep:
                continue
            if existing['state'] == 'ready':
                raise InvalidData('Existing ready representation differs; use a separate empty experimental database')
            store.index_record(record['memory_id'],rep)
        row = store.connection.execute('SELECT valid FROM study_snapshot WHERE snapshot_id=%s',(manifest['snapshot_id'],)).fetchone()
        if row is None:
            store.freeze_snapshot(manifest['snapshot_id'],digest(manifest))
        preflight(data,store,work)
        print('PASS: frozen source/representation/DB hashes verified; model-free restoration is a replay only')
    finally:
        store.close()


if __name__ == '__main__':
    main()
