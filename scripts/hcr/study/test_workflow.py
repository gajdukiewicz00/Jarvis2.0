"""Workflow integration with real SQL and explicit model doubles, separate from live study."""
import copy
import json
from pathlib import Path

import pytest

from . import cli
from .core import InvalidData, Representations, digest, read_json, write_json
from .dataset import build
from .test_core import ProviderDouble
from .test_store import stores, insert, qrep


def pilot_in_namespace(store):
    data=build(True)
    for row in data['memories']+data['queries']:
        row['namespace']=store.namespace
    return data


def test_index_export_and_idempotent_resume(stores,tmp_path):
    store,_=stores
    data=pilot_in_namespace(store)
    store.import_records(data['memories'][:3])
    provider=Representations(store.config,ProviderDouble())
    first=cli.index(store,provider,tmp_path)
    assert first=={'ready':3,'errors':0,'reused':0}
    second=cli.index(store,provider,tmp_path)
    assert second=={'ready':0,'errors':0,'reused':3}
    path=next((tmp_path/'memories').glob('*.json'))
    rep=read_json(path);rep['status']='tampered';write_json(path,rep)
    with pytest.raises(InvalidData):cli.index(store,provider,tmp_path)


def test_index_errors_have_explicit_state_no_fake_vectors(stores,tmp_path):
    store,_=stores
    store.import_records(pilot_in_namespace(store)['memories'][:1])
    provider=Representations(store.config,ProviderDouble([RuntimeError('injected')]))
    assert cli.index(store,provider,tmp_path)['errors']==1
    row=store.records()[0]
    assert row['state']=='error'
    assert store.connection.execute('SELECT count(*) FROM memory_chunk').fetchone()[0]==0
    assert read_json(next((tmp_path/'memories').glob('*.json')))['status']=='error'


def test_prepare_retains_failed_queries_and_resumable_valid_results(tmp_path):
    data=build(True); data['queries']=data['queries'][:2]
    provider=Representations(adapter=ProviderDouble())
    assert cli.prepare_queries(data,provider,tmp_path)==[]
    count=len(provider.adapter.prompts)
    assert cli.prepare_queries(data,provider,tmp_path)==[]
    assert len(provider.adapter.prompts)==count
    second=tmp_path/'failure'
    provider.adapter.outputs=[RuntimeError('injected')]
    assert len(cli.prepare_queries(data,provider,second))==2
    stored=read_json(next((second/'queries').glob('*.json')))
    assert stored['status']=='query_error' and stored['semantic']['status']=='ready'


def test_freeze_preflight_evaluation_and_three_replays(stores,tmp_path,monkeypatch):
    store,_=stores
    # Dataset validator enforces real pilot quotas; namespace is the test's isolated schema.
    data=pilot_in_namespace(store)
    original_validate=cli.validate
    def validate_test_namespace(data,pilot=False):
        normalized=copy.deepcopy(data)
        for row in normalized['memories']+normalized['queries']:row['namespace']='pilot'
        return original_validate(normalized,True)
    monkeypatch.setattr(cli,'validate',validate_test_namespace)
    store.import_records(data['memories'])
    provider=Representations(store.config,ProviderDouble())
    cli.index(store,provider,tmp_path)
    cli.prepare_queries(data,provider,tmp_path)
    frozen=cli.freeze(data,store,tmp_path)
    assert frozen['evaluation_status']=='frozen before first quality calculation'
    assert cli.preflight(data,store,tmp_path)==frozen
    output=cli.evaluate(data,store,provider,tmp_path,repetitions=3)
    receipt=read_json(output/'run.json')
    assert receipt['query_mode_records_per_repeat']==60
    assert receipt['exact_cached_repeatability'] and receipt['source_integrity']
    assert len(read_json(output/'queries-1.json'))==60
    assert (output/'queries-1.csv').is_file()
    with pytest.raises(InvalidData):cli.freeze(data,store,tmp_path)
    changed=copy.deepcopy(data);changed['queries'][0]['query']='different query'
    with pytest.raises(InvalidData,match='dataset_hash'):cli.preflight(changed,store,tmp_path)
    artifact=next((tmp_path/'queries').glob('*.json'));artifact.write_text('{}')
    with pytest.raises(InvalidData,match='artifact mismatch'):cli.preflight(data,store,tmp_path)
    store.delete(data['memories'][0]['memory_id'])
    with pytest.raises(InvalidData,match='invalidated'):cli.preflight(data,store,tmp_path)


def test_empty_frozen_index_blocked(stores,tmp_path):
    store,_=stores
    data=build(True)
    with pytest.raises(InvalidData):cli.freeze(data,store,tmp_path)


def test_cli_commands_and_runtime_errors(stores,tmp_path,monkeypatch,capsys):
    a,_=stores;insert(a)
    provider=Representations(a.config,ProviderDouble())
    monkeypatch.setattr(cli,'open_store',lambda *args,**kwargs:a)
    monkeypatch.setattr(a,'close',lambda:None)
    monkeypatch.setattr(cli,'Representations',lambda config:provider)
    cli.main(['search','--namespace',a.namespace,'--query','question','--mode','fusion','--work-dir',str(tmp_path)])
    assert json.loads(capsys.readouterr().out)['status']=='success'
    cli.main(['evidence','--namespace',a.namespace,'--memory-id','m1','--work-dir',str(tmp_path)])
    assert json.loads(capsys.readouterr().out)['memory_id']=='m1'
    cli.main(['export','--namespace',a.namespace,'--output',str(tmp_path/'sources.json'),'--work-dir',str(tmp_path)])
    assert read_json(tmp_path/'sources.json')['sources'][0]['memory_id']=='m1'
    cli.main(['delete','--namespace',a.namespace,'--memory-id','m1','--work-dir',str(tmp_path)])
    with pytest.raises(InvalidData):cli.main(['export','--namespace',a.namespace,'--work-dir',str(tmp_path)])


def test_open_store_requires_configuration(monkeypatch,tmp_path):
    monkeypatch.setattr(cli,'RUNTIME',tmp_path/'missing')
    monkeypatch.delenv('HCR_STUDY_DSN',raising=False)
    monkeypatch.delenv('HCR_NAMESPACE_TOKEN',raising=False)
    with pytest.raises(InvalidData):cli.open_store('missing',{})
