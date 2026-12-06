"""100 real local dependency checks spanning two hours; resumable evidence, no simulated time."""
import argparse
from datetime import datetime, timezone
import json
from pathlib import Path
import time
from urllib.request import urlopen

import psycopg

from .local_setup import RUNTIME


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--seconds', type=float, default=7200)
    parser.add_argument('--samples', type=int, default=100)
    args = parser.parse_args()
    if args.samples < 2 or args.seconds < 0:
        parser.error('At least two samples and a nonnegative duration required')
    args.output.parent.mkdir(parents=True, exist_ok=True)
    if args.output.exists():
        parser.error('Refusing to overwrite an existing observation')
    dsn = json.loads(RUNTIME.read_text())['dsn']
    start = time.monotonic()
    with args.output.open('x') as stream:
        for i in range(args.samples):
            time.sleep(max(0, start + args.seconds * i / (args.samples - 1) - time.monotonic()))
            sample_start = time.monotonic()
            record = {'sample': i + 1, 'at': datetime.now(timezone.utc).isoformat(),
                      'session_elapsed_seconds': sample_start - start,
                      'scope': 'local research dependencies: PostgreSQL/pgvector SQL and pinned Ollama availability'}
            try:
                with psycopg.connect(dsn, connect_timeout=5) as conn:
                    conn.execute('CREATE EXTENSION IF NOT EXISTS vector')
                    assert conn.execute("SELECT 1-('[1,0]'::vector <=> '[1,0]'::vector)").fetchone()[0] == 1
                with urlopen('http://127.0.0.1:11434/api/tags', timeout=5) as response:
                    models = json.load(response)['models']
                assert any(m['digest'] == 'e97f2035e1a9b0f93f8a5440ddda8b037a7cf2f1efd7f3434e803d006261103e' for m in models)
                record['status'] = 'success'
            except Exception as error:
                record.update(status='error', error_type=type(error).__name__)
            record['elapsed_ms'] = (time.monotonic() - sample_start) * 1000
            stream.write(json.dumps(record) + '\n')
            stream.flush()
            print(f"Health {i + 1}/{args.samples}: {record['status']}", flush=True)


if __name__ == '__main__':
    main()
