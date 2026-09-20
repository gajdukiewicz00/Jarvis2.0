import hashlib
import json
from pathlib import Path
import platform
import subprocess
import sys
from urllib.request import Request, urlopen

root = Path.cwd()
sys.path.insert(0, str(root / 'scripts/hcr'))
import run
from adapter import JarvisAdapter
from huggingface_hub import snapshot_download
import psycopg

frozen = root / 'docs/research/hcr/results/frozen-v2'
prepared = root / 'docs/research/hcr/results/prepared-v2'
original_run = root / 'docs/research/hcr/results/run-v2'
config, _ = run.verify_frozen(frozen)
run.verify_prepared(frozen, prepared)
metadata = json.loads((original_run / 'run.json').read_text())
for name, expected in metadata['outputs'].items():
    assert run.digest(original_run / name) == expected, name
assert run.digest(root / 'scripts/hcr/protocol.json') == run.digest(frozen / 'protocol.json')
JarvisAdapter(config)._verify_bridge_sources()
original_runtime = json.loads((frozen / 'runtime.json').read_text())
def command(args):
    value = subprocess.run(args, capture_output=True, text=True, check=True)
    return {'command': args, 'stdout': value.stdout.strip(), 'stderr': value.stderr.strip(), 'exit_code': value.returncode}
def local_json(path, payload=None):
    request = Request(config['generation']['base_url'] + path,
                      data=None if payload is None else json.dumps(payload).encode(),
                      headers={'Content-Type': 'application/json'})
    with urlopen(request, timeout=30) as response:
        return json.load(response)
tag = next(m for m in local_json('/api/tags')['models'] if m['name'] == config['generation']['model'])
assert tag['digest'] == config['generation']['model_digest'], 'generator digest mismatch'
show = local_json('/api/show', {'model': config['generation']['model']})
model_path = Path(snapshot_download(config['embedding']['model_name'],
                 revision=config['embedding']['model_revision'], local_files_only=True))
assert (model_path / 'model.safetensors').is_file()
with psycopg.connect(config['database']['dsn']) as connection:
    db = connection.execute('SELECT current_database(),version()').fetchone()
    assert db[0] == 'hcr_experiment'
    vector = connection.execute("SELECT extversion FROM pg_extension WHERE extname='vector'").fetchone()[0]
    schemas = [row[0] for row in connection.execute("SELECT schema_name FROM information_schema.schemata WHERE schema_name LIKE 'hcr_%' ORDER BY schema_name").fetchall()]
container = json.loads(command(['docker', 'inspect', 'jarvis-hcr-pgvector'])['stdout'])[0]
expected_image = json.loads(command(['docker', 'image', 'inspect', config['database']['image']])['stdout'])[0]
assert container['Image'] == expected_image['Id'], 'container image mismatch'
assert container['Config']['Labels']['org.jarvis.purpose'] == 'hcr-synthetic-experiment'
assert container['State']['Running']
packages = command(['uv', 'pip', 'freeze', '--python', '.venv-hcr/bin/python'])
report = {
    'status': 'passed',
    'hash_verification': {'frozen_source_files': len(json.loads((frozen/'manifest.json').read_text())['sources']),
        'frozen_inputs': 'all matched', 'prepared': 'all matched', 'original_run_outputs': 'all matched',
        'active_protocol_matches_frozen': True, 'java_bridge_sources_match_build_manifest': True},
    'python_version': platform.python_version(), 'java': command(['java', '-version']),
    'docker_version': command(['docker', '--version']), 'maven_version': command(['mvn', '-version']),
    'embedding_cache': str(model_path), 'embedding_revision': config['embedding']['model_revision'],
    'generator': tag, 'generator_version': local_json('/api/version'),
    'generator_parameters': show.get('parameters'),
    'generator_parameters_match_frozen': show.get('parameters') == original_runtime['generation_parameters'],
    'generator_template_matches_frozen': hashlib.sha256(show.get('template','').encode()).hexdigest() == original_runtime['generation_template_sha256'],
    'database': {'database': db[0], 'postgres_version': db[1], 'pgvector_version': vector,
        'image': expected_image['RepoDigests'], 'container': container['Name'],
        'ports': container['NetworkSettings']['Ports'], 'existing_schemas': schemas},
    'packages': packages, 'packages_match_frozen': sorted(packages['stdout'].splitlines()) == sorted(original_runtime['pip_freeze']),
    'gpu': command(['nvidia-smi', '--query-gpu=name,memory.total,memory.free,driver_version', '--format=csv,noheader']),
}
output = root / 'docs/research/hcr/results/verification-20260920-runtime/environment.json'
with output.open('x') as file:
    json.dump(report, file, indent=2, ensure_ascii=False)
    file.write('\n')
print(json.dumps(report, indent=2, ensure_ascii=False))
