"""Create an isolated synthetic database; keep credentials outside Maven clean outputs."""
import json
import os
from pathlib import Path
import secrets
import subprocess
import time

ROOT = Path(__file__).resolve().parents[3]
RUNTIME = ROOT / '.hcr-study-private/runtime.json'
NAME = 'jarvis-hcr-study-v3'


def main():
    RUNTIME.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    if RUNTIME.exists():
        subprocess.run(['docker', 'start', NAME], check=True, stdout=subprocess.DEVNULL)
    else:
        secret = secrets.token_urlsafe(32)
        # Docker receives the secret via process environment, not command arguments.
        env = dict(os.environ, POSTGRES_PASSWORD=secret)
        subprocess.run(['docker', 'run', '-d', '--name', NAME,
                        '-p', '127.0.0.1:15434:5432', '-e', 'POSTGRES_PASSWORD',
                        '-e', 'POSTGRES_USER=hcr', '-e', 'POSTGRES_DB=hcr_study_v3',
                        'pgvector/pgvector:pg16'], env=env, check=True, stdout=subprocess.DEVNULL)
        fd = os.open(RUNTIME, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(fd, 'w') as stream:
            json.dump({'dsn': f'postgresql://hcr:{secret}@127.0.0.1:15434/hcr_study_v3',
                       'tokens': {name: secrets.token_urlsafe(32) for name in
                                  ['pilot', 'main', 'checks_a', 'checks_b', 'walkthrough']}}, stream)
    for _ in range(60):
        result = subprocess.run(['docker', 'exec', NAME, 'pg_isready', '-U', 'hcr',
                                 '-d', 'hcr_study_v3'], capture_output=True)
        if result.returncode == 0:
            print('Local isolated PostgreSQL ready; credentials in ignored .hcr-study-private/runtime.json (0600).')
            return
        time.sleep(1)
    raise SystemExit('PostgreSQL readiness timeout')


if __name__ == '__main__':
    main()
