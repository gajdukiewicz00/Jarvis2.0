#!/usr/bin/env bash
# Local dependencies + isolated synthetic PostgreSQL; no production service changes.
set -euo pipefail
hcr_root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
cd "$hcr_root"
if [[ ! -x .venv-hcr/bin/python ]]; then
    uv venv .venv-hcr --python python3
fi
uv pip install --python .venv-hcr/bin/python -r scripts/hcr/requirements.txt
HF_HUB_DISABLE_XET=1 .venv-hcr/bin/python - <<'PY'
import json
from huggingface_hub import snapshot_download
config = json.load(open('scripts/hcr/protocol.json'))['embedding']
print(snapshot_download(config['model_name'], revision=config['model_revision'],
    allow_patterns=['*.json', 'model.safetensors', 'sentencepiece.bpe.model', '1_Pooling/config.json']))
PY
hcr_image=$(.venv-hcr/bin/python -c 'import json; print(json.load(open("scripts/hcr/protocol.json"))["database"]["image"])')
if docker container inspect jarvis-hcr-pgvector >/dev/null 2>&1; then
    hcr_label=$(docker inspect --format '{{index .Config.Labels "org.jarvis.purpose"}}' jarvis-hcr-pgvector)
    if [[ "$hcr_label" != hcr-synthetic-experiment ]]; then
        echo 'Container name exists without HCR ownership label; refusing to reuse it' >&2
        exit 1
    fi
    if ! docker image inspect "$hcr_image" >/dev/null 2>&1; then
        docker pull "$hcr_image"
    fi
    hcr_expected_image=$(docker image inspect --format '{{.Id}}' "$hcr_image")
    hcr_existing_image=$(docker inspect --format '{{.Image}}' jarvis-hcr-pgvector)
    if [[ "$hcr_existing_image" != "$hcr_expected_image" ]]; then
        echo 'Existing HCR container image differs from the frozen digest; refusing reuse' >&2
        exit 1
    fi
    docker start jarvis-hcr-pgvector >/dev/null
else
    docker run -d --name jarvis-hcr-pgvector \
        --label org.jarvis.purpose=hcr-synthetic-experiment \
        -p 127.0.0.1:15432:5432 \
        -e POSTGRES_USER=hcr -e POSTGRES_PASSWORD=hcr_local_only -e POSTGRES_DB=hcr_experiment \
        "$hcr_image"
fi
for hcr_attempt in $(seq 1 30); do
    if docker exec jarvis-hcr-pgvector pg_isready -U hcr -d hcr_experiment >/dev/null 2>&1; then
        break
    fi
    sleep 1
done
docker exec jarvis-hcr-pgvector pg_isready -U hcr -d hcr_experiment
bash scripts/hcr/build-bridge.sh
.venv-hcr/bin/python - <<'PY'
import hashlib
import json
from pathlib import Path
import platform
import subprocess
from urllib.request import Request, urlopen
import psycopg

protocol = json.load(open('scripts/hcr/protocol.json'))
generation = protocol['generation']
def local_json(path, payload=None):
    body = None if payload is None else json.dumps(payload).encode()
    request = Request(generation['base_url'] + path, data=body, headers={'Content-Type': 'application/json'})
    with urlopen(request, timeout=30) as response:
        return json.load(response)
tag = next((m for m in local_json('/api/tags')['models'] if m['name'] == generation['model']), None)
if tag is None or tag['digest'] != generation['model_digest']:
    raise SystemExit('Frozen local generation model/digest is unavailable; no model substitution allowed')
show = local_json('/api/show', {'model': generation['model']})
with psycopg.connect(protocol['database']['dsn']) as connection:
    actual_db = connection.execute('SELECT current_database()').fetchone()[0]
    if not actual_db.startswith('hcr_'):
        raise SystemExit('Refusing non-experimental database')
    connection.execute('CREATE EXTENSION IF NOT EXISTS vector')
    database = {'postgres_version': connection.execute('SELECT version()').fetchone()[0],
                'pgvector_version': connection.execute("SELECT extversion FROM pg_extension WHERE extname='vector'").fetchone()[0]}
metadata = {
    'python_version': platform.python_version(),
    'pip_freeze': subprocess.check_output(['uv', 'pip', 'freeze', '--python', '.venv-hcr/bin/python'], text=True).splitlines(),
    'embedding': protocol['embedding'],
    'ollama_version': local_json('/api/version'),
    'generation_model': tag,
    'generation_parameters': show.get('parameters'),
    'generation_model_info': show.get('model_info'),
    'generation_template_sha256': hashlib.sha256(show.get('template', '').encode()).hexdigest(),
    'database': database,
    'docker_image': json.loads(subprocess.check_output(['docker', 'image', 'inspect', protocol['database']['image']], text=True))[0]['RepoDigests'],
}
Path('target/hcr/runtime.json').write_text(json.dumps(metadata, ensure_ascii=False, indent=2) + '\n')
print('Runtime fingerprint saved to target/hcr/runtime.json')
PY
echo 'HCR dependencies ready; generation requires the frozen local Ollama model.'
