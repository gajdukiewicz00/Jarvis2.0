"""Check documentation and replay the exact documented short demo without models.

Produces new evidence only. Research sources, original runs and journals are read-only.
"""
import argparse
import datetime
from fractions import Fraction
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
import textwrap
import time
from urllib.parse import unquote

ROOT=Path(__file__).resolve().parents[6]
HERE=Path(__file__).resolve().parent
DOCS=ROOT/'docs/research/hcr'
read=lambda p:json.loads(p.read_text())
sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest()


def write(path,data):
    with path.open('x') as output:
        json.dump(data,output,ensure_ascii=False,indent=2)
        output.write('\n')


def compare_numbers(left,right):
    if isinstance(left,dict):
        assert left.keys()==right.keys()
        for key in left:compare_numbers(left[key],right[key])
    elif isinstance(left,list):
        assert len(left)==len(right)
        for a,b in zip(left,right):compare_numbers(a,b)
    elif isinstance(left,float):
        assert abs(left-right)<=1e-12,(left,right)
    else:
        assert left==right,(left,right)


def blocks(path):
    return [textwrap.dedent(m) for m in re.findall(
        r'^[ \t]*```bash\n(.*?)^[ \t]*```',path.read_text(),re.M|re.S)]


def run_block(marker,out):
    guide=DOCS/'demo-guide.md'
    selected=[b for b in blocks(guide) if marker in b]
    assert len(selected)==1,(marker,len(selected))
    out.mkdir()
    script=out/'commands.sh'
    script.write_text(selected[0])
    begun=datetime.datetime.now(datetime.timezone.utc).isoformat()
    tick=time.perf_counter()
    run=subprocess.run(['bash',str(script)],cwd=ROOT,text=True,capture_output=True)
    (out/'stdout.txt').write_text(run.stdout)
    (out/'stderr.txt').write_text(run.stderr)
    write(out/'command.json',{'argv':['bash',str(script)],'cwd':str(ROOT),
          'started_at_utc':begun,'elapsed_seconds':time.perf_counter()-tick,
          'exit_code':run.returncode,'script_sha256':sha(script),
          'source':'docs/research/hcr/demo-guide.md','marker':marker})
    assert run.returncode==0,(str(out),run.stderr,run.stdout[-2000:])
    return run.stdout


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--execute-demo',action='store_true')
    args=parser.parse_args()
    if args.execute_demo:
        run_block('HCR_IMAGE=',HERE/'guarded-start')
        output=run_block('HCR_DEMO_ID=',HERE/'short-demo')
        temp=Path(re.search(r'^Результаты: (.+)$',output,re.M)[1])
        shutil.copytree(temp/'replay',HERE/'short-demo/replay')
        shutil.copy2(temp/'evaluate.log',HERE/'short-demo/evaluate.log')
        original=read(DOCS/'results/run-v2/rankings.json')
        replay=read(temp/'replay/rankings.json')
        assert len(replay)==len(original)==45
        for a,b in zip(original,replay):
            assert {k:v for k,v in a.items() if k!='elapsed_ms'}=={
                   k:v for k,v in b.items() if k!='elapsed_ms'}
        assert read(DOCS/'results/run-v2/metrics.json')==read(temp/'replay/metrics.json')
        write(HERE/'short-demo/validation.json',{'status':'passed','rows':45,
              'quality_and_context_exactly_equal':True,'metrics_exactly_equal':True,
              'ignored_only':['elapsed_ms','run metadata timestamp/schema'],
              'generation_executed':False,'temporary_directory':str(temp)})
        output=run_block('HCR_OFFLINE_DIR=',HERE/'offline')
        match=re.search(r'^Новый offline-пересчёт: (.+)$',output,re.M)
        assert match,'Offline block must print output metrics path'
        temp=Path(match[1])
        compare_numbers(read(DOCS/'results/run-v2/metrics.json'),read(temp))
        shutil.copy2(temp,HERE/'offline/metrics.json')
        write(HERE/'offline/validation.json',{'status':'passed',
              'metrics_match_with_tolerance':1e-12,'model_or_database_calls':False})
        print('Exact guide SQL demo and offline blocks passed; no model calls.')
        return

    files=[DOCS/n for n in ('README.md','final-report.md','architecture.md',
        'demo-guide.md','defense-notes.md','experiment-history.md','references.md','editorial-review.md')]
    files.append(ROOT/'scripts/hcr/README.md')
    links=[]
    shell_blocks=0
    for file in files:
        assert file.is_file(),file
        for block in blocks(file):
            subprocess.run(['bash','-n'],input=block,text=True,check=True)
            shell_blocks+=1
        for href in re.findall(r'\[[^\]]+\]\(([^)]+)\)',file.read_text()):
            target=unquote(href.split('#',1)[0].strip('<>'))
            if not target or re.match(r'\w+://',target):continue
            path=(file.parent/target).resolve()
            assert path.exists() or path==HERE/'checks.json',(str(file),href)
            links.append([str(file.relative_to(ROOT)),href])
    base=read(HERE/'preservation-baseline.json')
    allowed={'docs/research/hcr/final-report.md','docs/research/hcr/demo-guide.md','scripts/hcr/README.md'}
    changed=[]
    for name,expected in base['sha256'].items():
        path=ROOT/name
        assert path.is_file(),name
        if sha(path)!=expected:changed.append(name)
    assert set(changed)<=allowed,('unexpected edits',set(changed)-allowed)
    manifest=read(DOCS/'results/frozen-v2/manifest.json')
    for name,expected in manifest['sources'].items():assert sha(ROOT/name)==expected,name
    frozen_checks=0
    for version in ('frozen-v1','frozen-v2'):
        frozen=DOCS/'results'/version
        for name,expected in read(frozen/'manifest.json')['frozen_files'].items():
            assert sha(frozen/name)==expected,(version,name)
            frozen_checks+=1
    original_evidence=sum(p.startswith('docs/research/hcr/results/') for p in base['sha256'])
    for folder in ('guarded-start','short-demo','offline'):
        path=HERE/folder/'commands.sh'
        assert path.read_text() in blocks(DOCS/'demo-guide.md'),('edited after execution',folder)
        assert read(HERE/folder/'command.json')['script_sha256']==sha(path)
    subprocess.run(['git','diff','--check','--','docs/research/hcr','scripts/hcr'],cwd=ROOT,check=True)
    benchmark=read(DOCS/'results/frozen-v2/benchmark.json')
    gold_sizes=[len(set(q['relevant_memory_ids'])) for q in benchmark['queries']]
    ceilings={str(k):sum((Fraction(min(k,n),n) for n in gold_sizes),Fraction())/len(gold_sizes)
              for k in (1,3,5)}
    semantic=read(DOCS/'results/run-v2/metrics.json')['by_mode']['semantic']['overall']['metrics']
    for k,ceiling in ceilings.items():
        assert abs(semantic[k]['recall']-float(ceiling))<1e-12
        assert semantic[k]['hit']==semantic[k]['mrr']==1
    table_pattern=r'^\| (Semantic|Classification|Hybrid) \| ([135]) \| ([0-9.]+) \| ([0-9.]+) \| ([0-9.]+) \|$'
    expected_rows=[]
    for relative in ('results/run-v2/metrics.json',
                     'results/verification-20260919/runtime/fresh-run/metrics.json',
                     'results/verification-20260920-runtime/fresh-run/metrics.json'):
        modes=read(DOCS/relative)['by_mode']
        for mode in ('Semantic','Classification','Hybrid'):
            for k in ('1','3','5'):
                values=modes[mode.lower()]['overall']['metrics'][k]
                expected_rows.append((mode,k,*[f'{values[key]:.4f}' for key in ('hit','recall','mrr')]))
    assert re.findall(table_pattern,(DOCS/'final-report.md').read_text(),re.M)==expected_rows
    assert re.findall(table_pattern,(DOCS/'demo-guide.md').read_text(),re.M)==expected_rows[:9]
    result={'status':'passed','checked_at_utc':datetime.datetime.now(datetime.timezone.utc).isoformat(),
        'document_files':len(files),'local_links_checked':len(links),'bash_blocks_checked':shell_blocks,
        'baseline_files_checked':len(base['sha256']),'existing_evidence_files_unchanged':original_evidence,
        'unrelated_user_files_unchanged':sum(not p.startswith(('scripts/hcr/','docs/research/hcr/')) for p in base['sha256']),
        'changed_baseline_documents':changed,'manifest_sources_unchanged':len(manifest['sources']),
        'frozen_input_checks':frozen_checks,
        'semantic_at_all_selected_metric_ceilings':True,
        'overall_table_rows_checked':36,
        'rounded_metric_values_in_tables_checked':108,
        'macro_recall_ceilings':{k:{'fraction':str(v),'decimal':float(v)} for k,v in ceilings.items()},
        'short_demo':read(HERE/'short-demo/validation.json'),'fact_check_status':read(HERE.parent/'review/fact_check.json')['status'],
        'offline':read(HERE/'offline/validation.json'),
        'document_sha256':{str(p.relative_to(ROOT)):sha(p) for p in files if p.name!='editorial-review.md'},
        'note':'Historical evidence preserved. No model generation during this editorial task.'}
    write(HERE/'checks.json',result)
    print(json.dumps(result,ensure_ascii=False,indent=2))


if __name__=='__main__':main()
