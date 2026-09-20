"""Final read-only preservation, manifest, command and documentation audit."""
import hashlib
import json
from pathlib import Path
import re
import subprocess
import textwrap
from urllib.parse import unquote

ROOT=Path(__file__).resolve().parents[5]
HERE=Path(__file__).resolve().parent
sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest()
read=lambda p:json.loads(p.read_text())
initial=read(HERE/'initial-state.json')['file_sha256']
allowed={
 'docs/research/hcr/demo-guide.md',
 'docs/research/hcr/verification-report.md',
 'docs/research/hcr/final-report.md',
 'docs/research/hcr/results/diagnostic-v1.md',
 'scripts/hcr/README.md',
}
changed=[]
for name,expected in initial.items():
 path=ROOT/name
 assert path.is_file(),('missing',name)
 if sha(path)!=expected:changed.append(name)
assert set(changed)<=allowed,('unexpected modifications',set(changed)-allowed)
manifest=read(ROOT/'docs/research/hcr/results/frozen-v2/manifest.json')
for name,expected in manifest['sources'].items():assert sha(ROOT/name)==expected,name
for name,expected in manifest['frozen_files'].items():assert sha(ROOT/'docs/research/hcr/results/frozen-v2'/name)==expected,name
protected=('docs/research/hcr/results/frozen-v1/','docs/research/hcr/results/frozen-v2/','docs/research/hcr/results/prepared-v1/','docs/research/hcr/results/prepared-v2/','docs/research/hcr/results/run-v2/')
source_digest=hashlib.sha256(json.dumps(manifest['sources'],sort_keys=True).encode()).hexdigest()
assert source_digest==manifest['code_sha256']
guide=(ROOT/'docs/research/hcr/demo-guide.md').read_text()
blocks=[textwrap.dedent(m) for m in re.findall(r'^[ \t]*```bash\n(.*?)^[ \t]*```',guide,re.M|re.S)]
for block in blocks:subprocess.run(['bash','-n'],input=block,text=True,check=True)
checked=[]
for directory in ('start-db','short-demo','environment','offline','stop-existing-noop','fresh-presentation','q13'):
 script=HERE/directory/(directory+'.sh')
 assert script.read_text() in blocks,('guide command changed after execution',directory)
 command=read(HERE/directory/'command.json')
 assert command['exit_code']==0
 assert command['script_sha256']==sha(script)
 checked.append(directory)
links=[]
for name in sorted(allowed):
 path=ROOT/name
 for target in re.findall(r'\[[^\]]+\]\(([^)]+)\)',path.read_text()):
  target=unquote(target.split('#',1)[0].strip('<>'))
  if not target or re.match(r'\w+://',target):continue
  resolved=(path.parent/target).resolve()
  assert resolved.exists() or resolved==HERE/'final-integrity.json',('missing documentation link',name,target)
  links.append({'document':name,'target':target})
result={
 'status':'passed',
 'baseline_files_checked':len(initial),
 'protected_files_unchanged':sum(p.startswith(protected) for p in initial),
 'non_hcr_user_files_unchanged':sum(not p.startswith(('scripts/hcr/','docs/research/hcr/')) for p in initial),
 'all_other_baseline_files_unchanged':len(initial)-len(changed),
 'expected_modified_documents':changed,
 'manifest_sources_verified':len(manifest['sources']),
 'manifest_frozen_files_verified':len(manifest['frozen_files']),
 'combined_code_sha256_matches':True,
 'bash_blocks_syntax_checked':len(blocks),
 'executed_guide_blocks_unchanged':checked,
 'documentation_links_checked':len(links),
 'short_demo_validation':read(HERE/'short-demo/validation.json'),
 'offline_validation':read(HERE/'offline/validation.json'),
}
with (HERE/'final-integrity.json').open('x') as out:json.dump(result,out,ensure_ascii=False,indent=2);out.write('\n')
print(json.dumps(result,ensure_ascii=False,indent=2))
