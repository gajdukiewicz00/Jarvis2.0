"""Real PostgreSQL/pgvector tests with analytical vectors; no live-LLM claims."""
import copy
import json
import os
import uuid

import pytest

from .core import DeadlineExceeded, Forbidden, IncompleteIndex, InvalidData, PROTOCOL_PATH, Representations, digest, read_json
from .engine import SearchEngine
from .local_setup import RUNTIME
from .store import StudyStore
from .test_core import ProviderDouble, unit_vector


@pytest.fixture
def stores():
    dsn = os.environ.get('HCR_TEST_DSN') or os.environ.get('HCR_STUDY_DSN')
    if not dsn and RUNTIME.exists():
        dsn = read_json(RUNTIME)['dsn']
    if not dsn:
        pytest.skip('Real PostgreSQL required: set HCR_TEST_DSN')
    config = read_json(PROTOCOL_PATH)
    created=[]
    try:
        for label in ('a','b'):
            name='test_' + label + '_' + uuid.uuid4().hex[:12]
            store=StudyStore(dsn,name,'test capability '+uuid.uuid4().hex,config,create=True)
            created.append(store)
        yield created
    finally:
        for store in created:
            store.connection.execute(store._sql.SQL('DROP SCHEMA {} CASCADE').format(store._sql.Identifier(store.schema)))
            store.connection.execute('DELETE FROM hcr_study_registry.namespace WHERE name=%s',(store.namespace,))
            store.close()


def insert(store, mid='m1', text='A synthetic original fact', content=None, labels=None, chunks=1):
    record=dict(memory_id=mid,scenario_id='s1',namespace=store.namespace,text=text)
    store.import_records([record])
    representation={'chunks':[text+f' chunk {i}' for i in range(chunks)],
                    'content_vectors':[content or unit_vector()] * chunks,
                    'descriptions':['first meaning','second meaning','third meaning'],
                    'classification_vectors':labels or [unit_vector(),unit_vector(1),unit_vector(2)],
                    'config_hash':store.config_hash,'input_hash':digest(text),'status':'ready',
                    'provenance':{'provider':'analytical integration-test fixture'}}
    store.index_record(mid,representation)
    return representation


def qrep(store, vector=None, labels=None):
    return dict(query='question',input_hash=digest('question'),config_hash=store.config_hash,status='ready',
                content_vector=vector or unit_vector(),classification_vectors=labels or [unit_vector(),unit_vector(1),unit_vector(2)],
                descriptions=['first query meaning','second query meaning','third query meaning'])


def test_real_cosine_direction_max_aggregation_before_top20(stores):
    a,_=stores
    insert(a,'a',chunks=25)
    for i in range(24): insert(a,f'b{i:02}')
    insert(a,'negative',content=[-x for x in unit_vector()])
    result=a.retrieve('question','hybrid',qrep(a))
    assert len(result['branch_candidates']['semantic'])==20
    assert [h['memory_id'] for h in result['branch_candidates']['semantic']]==['a']+[f'b{i:02}' for i in range(19)]
    assert [h['memory_id'] for h in result['hits']]==['a','b00','b01','b02','b03']
    assert result['hits'][0]['score']==2/61
    assert len({h['memory_id'] for h in result['hits']})==5


def test_all_nine_pairs_including_third_against_third(stores):
    a,_=stores
    insert(a,'a',labels=[unit_vector(0),unit_vector(1),unit_vector(2)])
    insert(a,'b',labels=[unit_vector(0),unit_vector(1),unit_vector(5)])
    representation=qrep(a,labels=[unit_vector(3),unit_vector(4),unit_vector(2)])
    result=a.retrieve('question','classification',representation)
    assert [h['memory_id'] for h in result['hits']]==['a']
    assert result['hits'][0]['score']==1
    assert result['hits'][0]['matched_descriptions']=={'memory_description':'third meaning','query_description':'third query meaning','score':1}


def test_content_max_uses_best_chunk(stores):
    a,_=stores
    representation=insert(a,'a',chunks=2)
    representation['content_vectors']=[unit_vector(1),unit_vector(0)]
    a.index_record('a',representation)
    assert a.retrieve('question','semantic',qrep(a))['hits'][0]['score']==1


def test_import_atomic_duplicates_invalid_namespace_safe_reimport(stores):
    a,b=stores
    record=dict(memory_id='a',scenario_id='s',namespace=a.namespace,text='source')
    with pytest.raises(InvalidData):a.import_records([record,record])
    assert a.records()==[]
    with pytest.raises(Forbidden):a.import_records([dict(record,namespace=b.namespace)])
    assert a.import_records([record])['imported_or_updated']==1
    assert a.import_records([record])['unchanged']==1
    with pytest.raises(InvalidData):a.import_records([dict(record,text='different')])
    assert a.evidence('a')['text']=='source'
    with pytest.raises(IncompleteIndex):a.ready()


def test_update_removes_old_vectors_invalidates_snapshots_and_cache(stores):
    a,_=stores
    insert(a,'a')
    a.freeze_snapshot('snap','hash')
    a.cache_put('query','query',{'old':'query representation'})
    a.cache_put('result','result',{'old':'result'})
    a.import_records([dict(memory_id='a',scenario_id='s1',namespace=a.namespace,text='updated source')],replace=True)
    assert a.cache_get('query','query') is None and a.cache_get('result','result') is None
    assert a.connection.execute('SELECT count(*) FROM hcr_classification').fetchone()[0]==0
    assert a.connection.execute('SELECT count(*) FROM memory_chunk').fetchone()[0]==0
    with pytest.raises(InvalidData):a.check_snapshot('snap','hash')
    with pytest.raises(IncompleteIndex):a.ready()
    rep=insert(a,'a',text='updated source',content=unit_vector(1),labels=[unit_vector(1)]*3)
    # Distinct text descriptions may have identical embeddings; identity remains per source.
    assert a.retrieve('question','semantic',qrep(a))['hits']==[]


@pytest.mark.parametrize('case',range(20))
def test_twenty_cross_namespace_denials_include_cache_and_evidence(stores,case):
    a,b=stores
    insert(a,'same-id',text='Namespace A synthetic fact')
    insert(b,'same-id',text='Namespace B synthetic fact')
    a.cache_put('shared-key','result',{'private':'A'})
    b.cache_put('shared-key','result',{'private':'B'})
    operation=case%5
    with pytest.raises(Forbidden):
        if operation==0:a.retrieve('question','semantic',qrep(a),namespace=b.namespace)
        elif operation==1:a.retrieve('question','hybrid',qrep(a),namespace=b.namespace)
        elif operation==2:a.evidence('same-id',namespace=b.namespace)
        elif operation==3:a.delete('same-id',namespace=b.namespace)
        else:a.cache_get('shared-key','result',namespace=b.namespace)
    assert a.cache_get('shared-key','result')=={'private':'A'}
    assert b.cache_get('shared-key','result')=={'private':'B'}
    assert a.evidence('same-id')['text'] != b.evidence('same-id')['text']


def test_wrong_capability_cannot_open_an_existing_namespace(stores):
    a,_=stores
    with pytest.raises(Forbidden):
        dsn = os.environ.get('HCR_TEST_DSN') or os.environ.get('HCR_STUDY_DSN') or read_json(RUNTIME)['dsn']
        StudyStore(dsn,a.namespace,'incorrect capability '*3,a.config,create=True)


def test_cascade_deletion_all_modes_and_receipt_under_five_seconds(stores):
    a,_=stores
    insert(a,'delete-me')
    a.freeze_snapshot('snap','hash')
    a.cache_put('q','query',{'text':'cached synthetic query'})
    a.cache_put('r','result',{'memory_id':'delete-me'})
    receipt=a.delete('delete-me')
    assert receipt['status']=='deleted' and receipt['elapsed_ms']<5000
    assert 'text' not in receipt
    for table in ('conversation_message','hcr_memory','memory_chunk','hcr_classification','study_record','study_cache'):
        assert a.connection.execute(f'SELECT count(*) FROM {table}').fetchone()[0]==0
    for mode in ('semantic','classification','hybrid'):
        assert a.retrieve('question',mode,qrep(a))['hits']==[]
    with pytest.raises(InvalidData):a.check_snapshot('snap','hash')


def test_real_database_failure_rolls_back_and_blocks_incomplete_deletion(stores):
    a,_=stores
    insert(a,'a')
    a.connection.execute("CREATE FUNCTION reject_delete() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'injected database failure'; END $$")
    a.connection.execute('CREATE TRIGGER reject_source_delete BEFORE DELETE ON conversation_message FOR EACH ROW EXECUTE FUNCTION reject_delete()')
    receipt=a.delete('a')
    assert receipt['status']=='incomplete_deletion' and receipt['namespace_blocked']
    assert a.evidence('a')['text']=='A synthetic original fact'
    with pytest.raises(IncompleteIndex):a.ready()


def test_query_cache_bypass_failure_visibility_and_no_fallback(stores):
    a,b=stores
    insert(a)
    provider=Representations(a.config,ProviderDouble())
    engine=SearchEngine(a,provider)
    first=engine.search('question','hybrid')
    second=engine.search('question','hybrid')
    assert first['status']==second['status']=='success'
    assert second['cache_status']=='result_hit' and len(provider.adapter.prompts)==1
    fresh=engine.search('question','hybrid',fresh=True)
    assert fresh['cache_status']=='bypass' and len(provider.adapter.prompts)==2
    assert engine.search('question','semantic',namespace=b.namespace)['error_type']=='forbidden'
    assert engine.search(' ','semantic')['error_type']=='invalid_data'
    assert engine.search('question','unknown')['error_type']=='invalid_data'
    provider.adapter.outputs=[RuntimeError('injected provider failure')]
    failed=engine.search('new question','classification',fresh=True)
    assert failed['status']=='error' and failed['hits']==[] and failed['mode']=='classification'
    assert failed['error_type']=='provider_failure' and failed['elapsed_ms']>0


def test_cached_failed_classification_preserves_semantic_without_fallback(stores):
    a,_=stores; insert(a)
    provider=Representations(a.config,ProviderDouble()); engine=SearchEngine(a,provider)
    representation={'status':'query_error','semantic':qrep(a),'error_type':'provider_failure'}
    assert engine.search('question','semantic',frozen=representation)['status']=='success'
    for mode in ('classification','hybrid'):
        assert engine.search('question',mode,frozen=representation)['status']=='error'


def test_missing_index_and_database_failure_are_not_empty_success(stores):
    a,_=stores
    provider=Representations(a.config,ProviderDouble());engine=SearchEngine(a,provider)
    assert engine.search('question','semantic')['status']=='success'
    a.import_records([dict(memory_id='pending',scenario_id='s',namespace=a.namespace,text='pending memory')])
    assert engine.search('question','semantic')['error_type']=='incomplete_index'
    a.connection.execute('ALTER TABLE memory_chunk RENAME TO temporarily_missing')
    assert engine.search('question','semantic')['status']=='error'


def test_query_timeout_receipt_preserves_requested_mode(stores):
    a,_=stores;insert(a)
    provider=Representations(a.config,ProviderDouble([DeadlineExceeded('injected provider timeout')]))
    result=SearchEngine(a,provider).search('question','hybrid',fresh=True)
    assert result['status']=='error' and result['mode']=='hybrid'
    assert result['error_type']=='timeout' and result['elapsed_ms']>0 and result['hits']==[]
    assert len(provider.adapter.prompts)==1
