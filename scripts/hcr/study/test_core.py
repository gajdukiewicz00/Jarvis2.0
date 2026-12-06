"""Independent numerical examples and synthetic provider failure doubles; no live-quality claims."""
import copy
import json
import math
import time

import pytest

from scripts.hcr.ranking import aggregate_max, rrf
from .core import (DeadlineExceeded, InvalidData, PROTOCOL_PATH, ProviderFailure,
                   Representations, deadline, digest, read_json, validate_descriptions,
                   validate_id, validate_query_representation, validate_text)
from .dataset import build, generate, validate
from .statistics import paired_inference, percentile, quality, summarize


def unit_vector(i=0):
    return [1.0 if j == i else 0.0 for j in range(384)]


class ProviderDouble:
    """Explicit transport double; unit tests do not represent real LLM quality."""
    def __init__(self, outputs=None):
        self.outputs = outputs or [['source meaning', 'another description', 'third perspective']]
        self.prompts = []
        self.embedding_calls = []
        self.chunk_calls = []

    def generate(self, prompt, text):
        self.prompts.append((prompt, text))
        value = self.outputs[min(len(self.prompts) - 1, len(self.outputs) - 1)]
        if isinstance(value, Exception):
            raise value
        return {'raw_response': json.dumps({'classifications': value}), 'model':'test-double',
                'usage':{'total':10}, 'elapsed_ms':1}

    def chunk(self, text):
        self.chunk_calls.append(text)
        return ['user: ' + text]

    def embed(self, texts, input_type):
        self.embedding_calls.append((list(texts),input_type))
        return [unit_vector() for _ in texts]

    def close(self):
        pass


@pytest.mark.parametrize('bad', [None, '', '  ', 14, 'x' * 16001])
def test_invalid_text(bad):
    with pytest.raises(InvalidData):
        validate_text(bad)


@pytest.mark.parametrize('bad', [None, '', 'a/b', 'a b', 'a' * 97, '\u0424'])
def test_invalid_ids(bad):
    with pytest.raises(InvalidData):
        validate_id(bad)


@pytest.mark.parametrize('bad', [None, [], ['a','b'], ['a','b','c','d'], ['a','','c'],
                                ['same',' SAME ','other'], ['one two three four five six seven eight nine','b','c']])
def test_description_constraints(bad):
    with pytest.raises(InvalidData):
        validate_descriptions(bad)


def test_description_word_rule_and_whitespace():
    assert validate_descriptions(['one-two three, four\tfive six seven eight nine',' b  c ','d']) == [
        'one-two three, four five six seven eight nine', 'b c', 'd']


def test_classification_bounded_retry_and_provenance():
    adapter = ProviderDouble([['too many words in this deliberately long invalid classification now','b','c'],
                              ['short source meaning','different source wording','another valid meaning']])
    provider = Representations(adapter=adapter)
    result = provider.describe('Only supplied facts.', 'memory')
    assert len(adapter.prompts) == 2
    assert adapter.prompts[0][1] == adapter.prompts[1][1] == 'Only supplied facts.'
    assert result['attempts'][0]['status'] == 'error'
    assert result['attempts'][0]['validation_error']
    assert result['status'] == 'ready' and result['config_hash'] == provider.config_hash
    assert result['input_sha256'] != result['prompt_sha256']


def test_invalid_generation_never_fabricates_descriptions():
    provider = Representations(adapter=ProviderDouble([['duplicate','duplicate','other']]))
    with pytest.raises(ProviderFailure) as caught:
        provider.describe('input', 'memory')
    assert len(caught.value.attempts) == provider.config['generation']['max_attempts']
    assert all(a['status'] == 'error' for a in caught.value.attempts)


@pytest.mark.parametrize('mode,generated,embedding_calls', [('semantic',False,1),('classification',True,1),('hybrid',True,2)])
def test_query_mode_calls_real_orchestration(mode, generated, embedding_calls):
    adapter = ProviderDouble()
    provider = Representations(adapter=adapter)
    result = provider.query('test question', mode)
    assert bool(adapter.prompts) == generated
    assert len(adapter.embedding_calls) == embedding_calls
    assert all(kind == 'query' for _,kind in adapter.embedding_calls)
    validate_query_representation(result, 'test question', mode, provider.config_hash)
    with pytest.raises(InvalidData):
        validate_query_representation(result, 'different question', mode, provider.config_hash)


def test_memory_prefix_applied_exactly_once_and_passage_embeddings():
    adapter = ProviderDouble(); provider = Representations(adapter=adapter)
    result = provider.memory('a source fact')
    assert adapter.chunk_calls == ['a source fact']
    assert result['chunks'] == ['user: a source fact']
    assert all(kind == 'passage' for _,kind in adapter.embedding_calls)
    assert len(result['classification_vectors']) == 3


def test_timeout_interrupts_blocking_provider_and_does_not_retry():
    provider = Representations(adapter=ProviderDouble([DeadlineExceeded('injected')]))
    with pytest.raises(DeadlineExceeded):
        provider.describe('text', 'query')
    assert len(provider.adapter.prompts) == 1
    start = time.monotonic()
    with pytest.raises(DeadlineExceeded):
        with deadline(.03):
            time.sleep(.2)
    assert time.monotonic() - start < .15


def test_max_before_twenty_and_ties():
    rows = [{'memory_id':'a','score':.99}] * 25 + [{'memory_id':f'b{i:02}','score':.8} for i in range(25)]
    ranked = aggregate_max(rows, limit=20)
    assert [r['memory_id'] for r in ranked] == ['a'] + [f'b{i:02}' for i in range(19)]


def test_rrf_independent_hand_calculation_missing_branch_and_equal_scores():
    sem = [{'memory_id':'a','rank':1,'score':.9}, {'memory_id':'c','rank':2,'score':.8}]
    cls = [{'memory_id':'b','rank':1,'score':.99}, {'memory_id':'c','rank':2,'score':.6}]
    hits = rrf(sem, cls, candidate_limit=20, limit=5, constant=60)
    assert [h['memory_id'] for h in hits] == ['c','a','b']
    assert [h['score'] for h in hits] == [2/62,1/61,1/61]
    assert rrf([], [], candidate_limit=20) == []
    assert rrf(sem, [], candidate_limit=20)[0]['score'] == 1/61


def test_rrf_twentieth_candidate_survives():
    sem = [{'memory_id':f'x{i:02}','rank':i,'score':1-i*.01} for i in range(1,21)]
    cls = [{'memory_id':'x20','rank':1,'score':.8}]
    assert rrf(sem,cls,candidate_limit=20)[0]['memory_id'] == 'x20'
    assert rrf(sem,cls,candidate_limit=20)[0]['score'] == 1/80+1/61


def test_metrics_have_source_fraction_not_query_success():
    assert quality(['a','b','c'], ['x','b','y','a','z']) == {
        'hit_at_5':1., 'recall_at_5':2/3, 'mrr_at_5':.5, 'all_sources':False}
    assert quality(['a'],['a'],failed=True)['recall_at_5'] == 0
    assert quality(['a'],[])['mrr_at_5'] == 0
    with pytest.raises(ValueError): quality([],[])
    with pytest.raises(ValueError): quality(['a'],['a','a'])


def test_statistics_known_null_and_constant_positive_effect():
    null = paired_inference([0]*50)
    assert null['two_sided_p'] == 1 and null['percentile_95_interval'] == [0,0]
    positive = paired_inference([.5]*50)
    assert positive['effect_recall_at_5'] == .5
    assert positive['percentile_95_interval'] == [.5,.5]
    assert positive['two_sided_p'] == 1/100001
    assert paired_inference([.5]*50) == positive
    assert percentile([0,10],.95) == 9.5


def test_statistics_scenario_average_not_query_pseudoreplication():
    rows=[]
    for i in range(50):
        for j in range(2):
            for mode in ('semantic','classification','hybrid'):
                ids = ['gold'] if mode=='hybrid' and j==0 else []
                rows.append(dict(query_id=f'q{i}-{j}',scenario_id=f's{i}',category='direct',mode=mode,status='success',metrics=quality(['gold'],ids)))
    result=summarize(rows)
    assert result['primary']['scenario_count']==50
    assert result['primary']['effect_recall_at_5']==.5
    assert set(result['primary']['scenario_differences'].values())=={.5}


def test_dataset_all_quotas_sources_and_disjointness(tmp_path):
    main,pilot=build(),build(True)
    assert validate(main)['categories']=={'direct':20,'paraphrase':20,'identifiers':15,'distractors':15,'multi_memory':15,'changed_decisions':15}
    assert validate(pilot,True)['queries']==20
    assert not {m['scenario_id'] for m in main['memories']} & {m['scenario_id'] for m in pilot['memories']}
    assert not {m['text'] for m in main['memories']} & {m['text'] for m in pilot['memories']}
    generate(tmp_path)
    assert (tmp_path/'main-human-review.csv').read_text().count('multi_memory')==15
    with pytest.raises(InvalidData): generate(tmp_path)


@pytest.mark.parametrize('mutation', ['duplicate_id','gold','quota','quote','namespace','question'])
def test_dataset_corruption_rejected(mutation):
    data=build()
    if mutation=='duplicate_id': data['memories'][1]['memory_id']=data['memories'][0]['memory_id']
    elif mutation=='gold': data['queries'][0]['gold_ids']=[]
    elif mutation=='quota': data['queries'].pop()
    elif mutation=='quote': data['queries'][0]['relevance'][0]['source_quote']='invented unsupported claim'
    elif mutation=='namespace': data['memories'][0]['namespace']='pilot'
    else: data['queries'][1]['query']=data['queries'][0]['query']
    with pytest.raises(InvalidData):validate(data)
