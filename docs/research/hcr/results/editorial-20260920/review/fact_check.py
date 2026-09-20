#!/usr/bin/env python3
"""Independent editorial fact-check; stdlib only, no HCR calculation imports."""
import argparse
from collections import Counter
from datetime import datetime, timezone
from fractions import Fraction
import hashlib
import json
from pathlib import Path
from zoneinfo import ZoneInfo

ROOT = Path(__file__).resolve().parents[6]
RESULTS = ROOT / 'docs/research/hcr/results'
MODES = ('semantic', 'classification', 'hybrid')
KS = (1, 3, 5)

def read(path):
    return json.loads(path.read_text(encoding='utf-8'))

def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def require(value, label):
    if not value:
        raise AssertionError(label)

def relative(path):
    return str(path.relative_to(ROOT))

def metric(gold, ids, k):
    positions = [i for i, item in enumerate(ids[:k], 1) if item in gold]
    return {'hit':Fraction(bool(positions)), 'recall':Fraction(len(set(ids[:k]) & gold), len(gold)),
            'mrr':Fraction(1, positions[0]) if positions else Fraction()}

def serialize(obj):
    if isinstance(obj, Fraction):
        return {'decimal':float(obj),'fraction':str(obj)}
    if isinstance(obj, dict):
        return {key:serialize(value) for key,value in obj.items()}
    if isinstance(obj, list):
        return [serialize(value) for value in obj]
    return obj

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output',type=Path,default=Path(__file__).with_suffix('.json'))
    args=parser.parse_args()
    require(not args.output.exists(),'Existing report must not be overwritten')
    initial={}
    def track(path):
        initial[relative(path)]=digest(path)
        return path
    def load(path):
        return read(track(path))
    frozen=RESULTS/'frozen-v2'
    benchmark=load(frozen/'benchmark.json')
    inputs={m['memory_id']:m['text'] for m in benchmark['memories']}
    categories=Counter(q['category'] for q in benchmark['queries'])
    require(len(inputs)==20 and len(benchmark['queries'])==15 and len(categories)==5 and set(categories.values())=={3},'pilot counts')
    metric_checks=0
    max_error=0.0
    profiles={
        'main-v2':(RESULTS/'prepared-v2',RESULTS/'run-v2'),
        'fresh-2026-09-19':(RESULTS/'verification-20260919/runtime/fresh-prepared',RESULTS/'verification-20260919/runtime/fresh-run'),
        'fresh-2026-09-20':(RESULTS/'verification-20260920-runtime/fresh-prepared',RESULTS/'verification-20260920-runtime/fresh-run')}
    reports, prepared_data, rankings={},{},{}
    for name,(prepared,run) in profiles.items():
        pmeta=load(prepared/'prepared-manifest.json')
        require(pmeta['manifest_sha256']==digest(frozen/'manifest.json'),'prepared frozen identity')
        for member,expected in pmeta['files'].items():
            require(digest(track(prepared/member))==expected,'prepared SHA '+member)
        pitems={str(path.relative_to(prepared)):load(path) for kind in ['memories','queries'] for path in sorted((prepared/kind).glob('*.json'))}
        require(len(pitems)==35,'prepared count')
        prepared_data[name]=pitems
        rmeta=load(run/'run.json')
        require(rmeta['prepared_manifest_sha256']==digest(prepared/'prepared-manifest.json'),'run prepared identity')
        require(rmeta['frozen_manifest_sha256']==digest(frozen/'manifest.json'),'run frozen identity')
        for member,expected in rmeta['outputs'].items():
            require(digest(track(run/member))==expected,'run SHA '+member)
        rows=load(run/'rankings.json')
        indexed={(r['mode'],r['query_id']):r for r in rows}
        require(len(indexed)==len(rows)==45,'all unique mode/query pairs')
        rankings[name]=indexed
        saved=load(run/'metrics.json')
        out={}
        for mode in MODES:
            computed=[]
            for q in benchmark['queries']:
                row=indexed.get((mode,q['query_id']))
                ids=[] if row is None or row.get('error') else [r['memory_id'] for r in row['results']]
                if row:
                    require([r['rank'] for r in row['results']]==list(range(1,len(row['results'])+1)),'contiguous ranks')
                    require(len(ids)==len(set(ids)),'unique result IDs')
                    require(row['context']==[{'memory_id':mid,'text':inputs[mid]} for mid in ids],'original context')
                m={str(k):metric(set(q['relevant_memory_ids']),ids,k) for k in KS}
                savedq=next(x for x in saved['by_mode'][mode]['per_query'] if x['query_id']==q['query_id'])
                require(savedq['retrieved_memory_ids']==ids and savedq['relevant_memory_ids']==q['relevant_memory_ids'],'metric query inputs')
                computed.append({'query_id':q['query_id'],'category':q['category'],'error':row is None or bool(row.get('error')),'metrics':m})
                for k in map(str,KS):
                    for key,val in m[k].items():
                        error=abs(float(val)-savedq['metrics'][k][key]); max_error=max(max_error,error)
                        require(error<=1e-12,'per-query metrics'); metric_checks+=1
            groups={}
            for category in ['overall',*categories]:
                selected=computed if category=='overall' else [r for r in computed if r['category']==category]
                calculated={str(k):{key:sum((r['metrics'][str(k)][key] for r in selected),Fraction())/len(selected)
                                     for key in ['hit','recall','mrr']} for k in KS}
                savedg=saved['by_mode'][mode]['overall'] if category=='overall' else saved['by_mode'][mode]['by_category'][category]
                require(savedg['query_count']==len(selected) and savedg['error_count']==sum(r['error'] for r in selected),'denominator counts')
                for k in map(str,KS):
                    for key,val in calculated[k].items():
                        error=abs(float(val)-savedg['metrics'][k][key]);max_error=max(max_error,error)
                        require(error<=1e-12,'aggregate metrics');metric_checks+=1
                groups[category]={'query_count':len(selected),'error_count':sum(r['error'] for r in selected),'metrics':calculated}
            out[mode]={'groups':groups,'per_query':computed}
        reports[name]={'run':relative(run),'prepared':relative(prepared),'prepared_at_utc':pmeta['created_at'],
                       'evaluated_at_utc':rmeta['created_at'],'schema':rmeta['schema'],'metrics':out}
    comparisons={}
    for base_name,next_name in [('main-v2','fresh-2026-09-19'),('main-v2','fresh-2026-09-20'),('fresh-2026-09-19','fresh-2026-09-20')]:
        original,new=prepared_data[base_name],prepared_data[next_name]
        label_changes=[key for key in original if original[key]['classification']['classifications']!=new[key]['classification']['classifications']]
        semantic_changes=[key for key in original if (original[key].get('embedding',original[key].get('embeddings'))!=new[key].get('embedding',new[key].get('embeddings')))]
        candidate_changes={mode:sum([r['memory_id'] for r in rankings[base_name][(mode,q['query_id'])]['candidates']]!=
                                   [r['memory_id'] for r in rankings[next_name][(mode,q['query_id'])]['candidates']] for q in benchmark['queries']) for mode in MODES}
        result_changes={mode:sum([r['memory_id'] for r in rankings[base_name][(mode,q['query_id'])]['results']]!=
                                [r['memory_id'] for r in rankings[next_name][(mode,q['query_id'])]['results']] for q in benchmark['queries']) for mode in MODES}
        deltas={mode:{k:{key:reports[next_name]['metrics'][mode]['groups']['overall']['metrics'][k][key]-
                        reports[base_name]['metrics'][mode]['groups']['overall']['metrics'][k][key]
                        for key in ['hit','recall','mrr']} for k in map(str,KS)} for mode in MODES}
        comparisons[base_name+' -> '+next_name]={'classification_changes':len(label_changes),'classification_changed_items':label_changes,
            'semantic_vectors_changed':semantic_changes,'candidate_order_changes_by_mode':candidate_changes,'result_order_changes_by_mode':result_changes,'overall_deltas':deltas}
    events=[]
    def event(path,kind,field='created_at'):
        obj=load(path); timestamp=obj[field]; dt=datetime.fromisoformat(timestamp)
        events.append({'kind':kind,'source':relative(path),'utc':timestamp,'warsaw':dt.astimezone(ZoneInfo('Europe/Warsaw')).isoformat()})
    event(RESULTS/'frozen-v1/manifest.json','v1 freeze')
    diagnostic=RESULTS/'prepared-v1/diagnostics/q05-1789675164125462794.json'
    event(diagnostic,'v1 classification failure, not evaluation')
    event(frozen/'manifest.json','v2 freeze')
    for name,(prepared,run) in profiles.items():
        event(prepared/'prepared-manifest.json',name+' complete preparation')
        event(run/'run.json',name+' evaluation')
    baseline=rankings['main-v2']; replays=[];aliases=[]
    known={digest(run/'run.json'):relative(run/'run.json') for prepared,run in profiles.values()}
    for path in sorted(RESULTS.rglob('run.json')):
        if 'editorial-20260920' in path.parts:continue
        meta=load(path)
        if digest(path) in known:
            if relative(path)!=known[digest(path)]:aliases.append({'path':relative(path),'identical_to':known[digest(path)]})
            continue
        require(meta['prepared_manifest_sha256']==digest(RESULTS/'prepared-v2/prepared-manifest.json'),'all other runs use baseline prepared')
        event(path,'cached retrieval replay')
        rows=load(path.parent/'rankings.json'); idx={(r['mode'],r['query_id']):r for r in rows}
        require(set(idx)==set(baseline),'cached complete combinations')
        quality_matches=all({k:v for k,v in row.items() if k!='elapsed_ms'}=={k:v for k,v in baseline[key].items() if k!='elapsed_ms'} for key,row in idx.items())
        metric_equal=load(path.parent/'metrics.json')==load(RESULTS/'run-v2/metrics.json')
        require(quality_matches and metric_equal,'cached replay equality')
        replays.append({'run':relative(path),'utc':meta['created_at'],'schema':meta['schema'],'quality_exact':quality_matches,'metrics_exact':metric_equal,
                        'elapsed_values_changed':sum(row['elapsed_ms']!=baseline[key]['elapsed_ms'] for key,row in idx.items())})
    v1=load(RESULTS/'frozen-v1/protocol.json');v2=load(frozen/'protocol.json')
    prompt1,prompt2=track(RESULTS/'frozen-v1/prompts.json'),track(frozen/'prompts.json')
    require(prompt1.read_bytes()==prompt2.read_bytes(),'identical prompts')
    require('response_format' not in v1['generation'] and v2['generation']['response_format']['type']=='json_schema','schema added')
    require(read(RESULTS/'frozen-v1/benchmark.json')==benchmark,'unchanged benchmark')
    raw_diag=load(diagnostic)
    partial={'memories':len(list((RESULTS/'prepared-v1/memories').glob('*.json'))),'queries':len(list((RESULTS/'prepared-v1/queries').glob('*.json'))),
             'complete_manifest_exists':(RESULTS/'prepared-v1/prepared-manifest.json').exists(),'diagnostic':raw_diag}
    samples={name:{key:{'text':pitems[key].get('text',pitems[key].get('query')),'classifications':pitems[key]['classification']['classifications']}
                   for key in ['queries/q05.json','memories/m10.json']} for name,pitems in prepared_data.items()}
    require(all(digest(ROOT/rel)==value for rel,value in initial.items()),'inputs unchanged during fact-check')
    output={'status':'passed','checked_at_utc':datetime.now(timezone.utc).isoformat(),'checker_sha256':digest(Path(__file__)),
        'metric_values_recomputed':metric_checks,'metric_max_abs_error':max_error,'method':'stdlib Fraction; no studied ranking/evaluation import; no DB/models',
        'chronology':sorted(events,key=lambda e:e['utc']),'reports':serialize(reports),'comparisons':serialize(comparisons),'cached_replays':replays,
        'duplicate_artifact_aliases':aliases,'v1_partial':partial,'prompts':{'identical':True,'sha256':digest(prompt1),'json_schema_added_in_v2':True},
        'classification_examples':samples,'checked_input_sha256':initial}
    with args.output.open('x',encoding='utf-8') as f:json.dump(output,f,ensure_ascii=False,indent=2);f.write('\n')
    print(json.dumps({'status':'passed','metric_values_recomputed':metric_checks,'metric_max_abs_error':max_error,
                      'cached_replays':len(replays),'duplicate_artifact_aliases':aliases,'comparisons':serialize(comparisons)},ensure_ascii=False,indent=2))

if __name__=='__main__':main()
