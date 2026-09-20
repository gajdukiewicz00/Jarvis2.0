set -euo pipefail
cd /home/kwaqa/Jarvis/Jarvis2.0
test -x .venv-hcr/bin/python
java -version
mvn -version
docker version --format '{{.Server.Version}}'
.venv-hcr/bin/python - <<'PY'
import importlib.metadata
import json
from pathlib import Path
import sys
from urllib.request import urlopen
from huggingface_hub import snapshot_download

sys.path.insert(0, 'scripts/hcr')
from run import verify_frozen, verify_prepared

frozen = Path('docs/research/hcr/results/frozen-v2')
config, _ = verify_frozen(frozen)
verify_prepared(frozen, Path('docs/research/hcr/results/prepared-v2'))
print('Frozen sources, inputs and prepared checksums: PASS')
runtime = json.loads((frozen / 'runtime.json').read_text())
expected = dict(line.split('==', 1) for line in runtime['pip_freeze'] if '==' in line)
for package in ('psycopg', 'torch', 'sentence-transformers', 'huggingface-hub'):
    actual = importlib.metadata.version(package)
    if actual != expected[package]:
        raise SystemExit(f'{package}: expected {expected[package]}, got {actual}')
    print(f'{package}=={actual}: PASS')
embedding = config['embedding']
snapshot = snapshot_download(embedding['model_name'], revision=embedding['model_revision'], local_files_only=True)
print('Pinned E5 local snapshot:', snapshot)
generation = config['generation']
with urlopen(generation['base_url'] + '/api/tags', timeout=15) as response:
    models = json.load(response)['models']
model = next((item for item in models if item['name'] == generation['model']), None)
if model is None or model['digest'] != generation['model_digest']:
    raise SystemExit('Frozen local LLM alias/digest is unavailable; no substitution')
print('Local LLM alias/digest: PASS', model['name'], model['digest'])
PY
docker exec jarvis-hcr-pgvector pg_isready -U hcr -d hcr_experiment
