"""Namespace-scoped extension of the existing PostgreSQL research adapter.

Capabilities protect application operations. The trusted local operator with
DB-owner credentials can bypass them; this is not a public multi-tenant service
and does not claim PostgreSQL RLS or resistance to an administrator.
"""
import hmac
import json
from pathlib import Path
import time
import uuid

from scripts.hcr.adapter import PgVectorStore, _vector
from scripts.hcr.ranking import rrf
from .core import (Forbidden, IncompleteIndex, InvalidData, digest, validate_id,
                   validate_text, validate_descriptions, validate_query_representation, validate_protocol)


class StudyStore(PgVectorStore):
    def __init__(self, dsn, namespace, token, config, create=False):
        validate_id(namespace)
        if not isinstance(token, str) or len(token) < 24:
            raise Forbidden('A namespace capability is required')
        self.namespace = namespace
        self.token_hash = digest(token)
        self.config = config
        validate_protocol(config)
        self.config_hash = digest(config)
        super().__init__(dsn, 'hcr_study_' + namespace, min_similarity=config['search']['min_similarity'])
        try:
            if create:
                with self.connection.transaction():
                    self.connection.execute('CREATE SCHEMA IF NOT EXISTS hcr_study_registry')
                    self.connection.execute('CREATE TABLE IF NOT EXISTS hcr_study_registry.namespace '
                                            '(name TEXT PRIMARY KEY, capability_hash TEXT NOT NULL)')
                    self.connection.execute('INSERT INTO hcr_study_registry.namespace VALUES(%s,%s) '
                                            'ON CONFLICT DO NOTHING', (namespace, self.token_hash))
            self.authorize()
            if create:
                super().initialize()
                with self.connection.transaction():
                    self.connection.execute(Path(__file__).with_name('schema.sql').read_text())
            self.connection.execute(self._sql.SQL('SET search_path TO {}, public').format(self._sql.Identifier(self.schema)))
            self.connection.execute("SET statement_timeout = '5000ms'")
        except Exception:
            self.connection.close()
            raise

    def authorize(self, namespace=None):
        if namespace is not None and namespace != self.namespace:
            raise Forbidden('Namespace access denied')
        row = self.connection.execute('SELECT capability_hash FROM hcr_study_registry.namespace WHERE name=%s',
                                      (self.namespace,)).fetchone()
        if row is None or not hmac.compare_digest(row[0], self.token_hash):
            raise Forbidden('Namespace access denied')

    def invalidate(self, reason):
        self.connection.execute('DELETE FROM study_cache')
        self.connection.execute('UPDATE study_state SET revision=revision+1')
        self.connection.execute('UPDATE study_snapshot SET valid=false,invalidation_reason=%s WHERE valid', (reason,))

    def import_records(self, records, replace=False):
        self.authorize()
        ids = []
        for record in records:
            ids.append(validate_id(record['memory_id']))
            validate_id(record['scenario_id'])
            validate_text(record['text'])
            if record.get('namespace') != self.namespace:
                raise Forbidden('Import namespace differs from the active namespace')
        if not records or len(ids) != len(set(ids)):
            raise InvalidData('Import requires nonempty records with unique IDs within the namespace')
        changed = 0
        with self.connection.transaction():
            for record in records:
                mid, text = record['memory_id'], record['text']
                existing = self.connection.execute('SELECT input_hash,scenario_id FROM study_record WHERE memory_id=%s', (mid,)).fetchone()
                if existing:
                    if existing == (digest(text), record['scenario_id']):
                        continue
                    if not replace:
                        raise InvalidData('Existing ID has different content; use explicit update')
                    self.connection.execute('DELETE FROM conversation_message WHERE id=(SELECT source_message_id FROM hcr_memory WHERE memory_id=%s)', (mid,))
                message_id = uuid.uuid5(uuid.NAMESPACE_URL, self.schema + ':memory:' + mid)
                self.connection.execute("INSERT INTO conversation_message(id,user_id,session_id,role,content) VALUES(%s,%s,%s,'user',%s)",
                                        (message_id, self.namespace, self.namespace, text))
                self.connection.execute('INSERT INTO hcr_memory VALUES(%s,%s)', (mid, message_id))
                self.connection.execute("INSERT INTO study_record(memory_id,scenario_id,input_hash,config_hash,state) VALUES(%s,%s,%s,%s,'pending')",
                                        (mid, record['scenario_id'], digest(text), self.config_hash))
                changed += 1
            if changed:
                self.invalidate('source import or update')
        return {'imported_or_updated': changed, 'unchanged': len(records) - changed}

    def records(self):
        self.authorize()
        rows = self.connection.execute('SELECT s.memory_id,s.scenario_id,c.content,s.state,s.input_hash,s.config_hash '
                                       'FROM study_record s JOIN hcr_memory m USING(memory_id) '
                                       'JOIN conversation_message c ON c.id=m.source_message_id ORDER BY memory_id COLLATE "C"').fetchall()
        return [dict(memory_id=r[0], scenario_id=r[1], text=r[2], state=r[3], input_hash=r[4], config_hash=r[5], namespace=self.namespace) for r in rows]

    def index_record(self, memory_id, representation):
        self.authorize()
        row = self.connection.execute('SELECT s.input_hash,m.source_message_id FROM study_record s JOIN hcr_memory m USING(memory_id) WHERE memory_id=%s', (memory_id,)).fetchone()
        if row is None:
            raise InvalidData('Unknown source ID')
        if representation.get('config_hash') != self.config_hash or representation.get('input_hash') != row[0]:
            raise InvalidData('Representation input/configuration hash mismatch')
        descriptions = validate_descriptions(representation['descriptions'])
        chunks, content = representation['chunks'], representation['content_vectors']
        labels = representation['classification_vectors']
        if not chunks or len(chunks) != len(content) or len(labels) != 3:
            raise InvalidData('Incomplete source representations')
        for chunk in chunks:
            validate_text(chunk)
        content = [_vector(v, 384) for v in content]
        labels = [_vector(v, 384) for v in labels]
        with self.connection.transaction():
            self.connection.execute('DELETE FROM memory_chunk WHERE study_memory_id=%s', (memory_id,))
            self.connection.execute('DELETE FROM hcr_classification WHERE memory_id=%s', (memory_id,))
            for i, (chunk, vector) in enumerate(zip(chunks, content)):
                self.connection.execute('INSERT INTO memory_chunk(id,user_id,source_message_ids,chunk_text,embedding,metadata,study_memory_id) VALUES(%s,%s,%s,%s,%s::vector,%s::jsonb,%s)',
                                        (uuid.uuid5(row[1], str(i)), self.namespace, [row[1]], chunk, vector, json.dumps({'chunk_index': i}), memory_id))
            for i, (text, vector) in enumerate(zip(descriptions, labels)):
                self.connection.execute('INSERT INTO hcr_classification VALUES(%s,%s,%s,%s::vector)', (memory_id, i, text, vector))
            self.connection.execute("UPDATE study_record SET state='ready',representation=%s::jsonb,config_hash=%s,error=NULL,updated_at=now() WHERE memory_id=%s",
                                    (json.dumps(representation), self.config_hash, memory_id))
            self.invalidate('representations indexed or replaced')

    def mark_error(self, memory_id, error):
        self.authorize()
        self.connection.execute("UPDATE study_record SET state='error',error=%s::jsonb,updated_at=now() WHERE memory_id=%s",
                                (json.dumps(error), memory_id))

    def ready(self):
        self.authorize()
        if self.connection.execute('SELECT deletion_incomplete FROM study_state').fetchone()[0]:
            raise IncompleteIndex('Namespace blocked after incomplete deletion; administrative repair required')
        rows = self.connection.execute("SELECT s.memory_id,s.state FROM study_record s WHERE s.state <> 'ready' OR s.config_hash <> %s "
                                       'OR (SELECT count(*) FROM hcr_classification c WHERE c.memory_id=s.memory_id) <> 3 '
                                       'OR NOT EXISTS(SELECT 1 FROM memory_chunk c WHERE c.study_memory_id=s.memory_id)', (self.config_hash,)).fetchall()
        if rows:
            raise IncompleteIndex('Incomplete/mismatched index: ' + ', '.join(f'{r[0]}:{r[1]}' for r in rows))

    def evidence(self, memory_id, namespace=None):
        self.authorize(namespace)
        row = self.connection.execute('SELECT s.scenario_id,c.content,s.representation,s.state FROM study_record s JOIN hcr_memory m USING(memory_id) '
                                      'JOIN conversation_message c ON c.id=m.source_message_id WHERE s.memory_id=%s', (memory_id,)).fetchone()
        if row is None:
            raise InvalidData('Source not found in active namespace')
        return dict(memory_id=memory_id, scenario_id=row[0], text=row[1], representation=row[2], state=row[3], namespace=self.namespace)

    def cache_get(self, key, kind, namespace=None):
        self.authorize(namespace)
        row = self.connection.execute('SELECT payload FROM study_cache WHERE cache_key=%s AND kind=%s AND config_hash=%s '
                                      'AND revision=(SELECT revision FROM study_state)', (key, kind, self.config_hash)).fetchone()
        return None if row is None else row[0]

    def cache_put(self, key, kind, payload, namespace=None):
        self.authorize(namespace)
        self.connection.execute('INSERT INTO study_cache(cache_key,kind,config_hash,revision,payload) '
                                'VALUES(%s,%s,%s,(SELECT revision FROM study_state),%s::jsonb) '
                                'ON CONFLICT(cache_key) DO UPDATE SET kind=excluded.kind,config_hash=excluded.config_hash,revision=excluded.revision,payload=excluded.payload',
                                (key, kind, self.config_hash, json.dumps(payload)))

    def retrieve(self, query, mode, representation, namespace=None):
        self.authorize(namespace)
        if mode not in ('semantic', 'classification', 'hybrid'):
            raise InvalidData('Unknown retrieval mode')
        validate_query_representation(representation, query, mode, self.config_hash)
        # A stable snapshot makes validation, branches, and source resolution atomic.
        with self.connection.transaction():
            self.connection.execute('SET TRANSACTION ISOLATION LEVEL REPEATABLE READ')
            self.ready()
            sem = super().semantic(representation['content_vector'], 20) if mode != 'classification' else []
            cls = super().classification(representation['classification_vectors'], 20) if mode != 'semantic' else []
            hits = rrf(sem, cls, candidate_limit=20, limit=5, constant=60) if mode == 'hybrid' else (sem if mode == 'semantic' else cls)[:5]
            branches = {'semantic': {h['memory_id']: h for h in sem}, 'classification': {h['memory_id']: h for h in cls}}
            output = []
            for hit in hits:
                mid = hit['memory_id']
                evidence = self.evidence(mid)
                matched = None
                if mode != 'semantic':
                    vectors = [_vector(v, 384) for v in representation['classification_vectors']]
                    match = self.connection.execute('WITH q AS (SELECT v::vector AS embedding,i FROM unnest(%s::text[]) WITH ORDINALITY AS t(v,i)) '
                                                    'SELECT c.classification_index,q.i-1,1-(c.embedding <=> q.embedding) AS score '
                                                    'FROM hcr_classification c CROSS JOIN q WHERE c.memory_id=%s '
                                                    'ORDER BY score DESC,c.classification_index,q.i LIMIT 1', (vectors, mid)).fetchone()
                    matched = {'memory_description': evidence['representation']['descriptions'][match[0]],
                               'query_description': representation['descriptions'][match[1]], 'score': float(match[2])}
                output.append(dict(hit, text=evidence['text'], scenario_id=evidence['scenario_id'],
                                   branches={b: v.get(mid) for b, v in branches.items()}, matched_descriptions=matched))
            return {'hits': output, 'branch_candidates': {'semantic': sem, 'classification': cls}}

    def freeze_snapshot(self, snapshot_id, manifest_hash):
        self.authorize()
        self.ready()
        self.connection.execute('INSERT INTO study_snapshot(snapshot_id,manifest_hash) VALUES(%s,%s)', (snapshot_id, manifest_hash))

    def check_snapshot(self, snapshot_id, manifest_hash):
        self.authorize()
        row = self.connection.execute('SELECT manifest_hash,valid FROM study_snapshot WHERE snapshot_id=%s', (snapshot_id,)).fetchone()
        if row != (manifest_hash, True):
            raise InvalidData('Frozen evaluation snapshot is missing, invalidated, or has a different hash')

    def delete(self, memory_id, namespace=None):
        self.authorize(namespace)
        start = time.monotonic()
        try:
            with self.connection.transaction():
                row = self.connection.execute('SELECT source_message_id FROM hcr_memory WHERE memory_id=%s FOR UPDATE', (memory_id,)).fetchone()
                if row is None:
                    raise InvalidData('Source not found in active namespace')
                self.invalidate('source deleted: ' + memory_id)
                self.connection.execute('DELETE FROM conversation_message WHERE id=%s', (row[0],))
                remaining = self.connection.execute('SELECT (SELECT count(*) FROM hcr_memory WHERE memory_id=%s) '
                                                    '+ (SELECT count(*) FROM memory_chunk WHERE study_memory_id=%s) '
                                                    '+ (SELECT count(*) FROM hcr_classification WHERE memory_id=%s) '
                                                    '+ (SELECT count(*) FROM study_record WHERE memory_id=%s) '
                                                    '+ (SELECT count(*) FROM study_cache)', (memory_id,) * 4).fetchone()[0]
                if remaining:
                    raise IncompleteIndex('Active derivatives remain')
        except InvalidData:
            raise
        except Exception as error:
            # The transaction rolls back; conservative block is durable if DB is reachable.
            blocked = False
            try:
                self.connection.execute('UPDATE study_state SET deletion_incomplete=true')
                blocked = True
            except Exception:
                pass
            return {'memory_id': memory_id, 'namespace': self.namespace, 'status': 'incomplete_deletion',
                    'error_type': type(error).__name__, 'namespace_blocked': blocked,
                    'elapsed_ms': (time.monotonic() - start) * 1000}
        return {'memory_id': memory_id, 'namespace': self.namespace, 'status': 'deleted',
                'active_derivatives_remaining': 0, 'elapsed_ms': (time.monotonic() - start) * 1000,
                'exports_and_backups': 'not erased; separate retention policy applies'}
