"""Verification-only command recorder. Does not alter prototype sources."""
import datetime
import json
from pathlib import Path
import subprocess
import sys
import time

root = Path(__file__).resolve().parents[5]
folder = Path(__file__).resolve().parent
name, *command = sys.argv[1:]
record = {'command': command, 'cwd': str(root),
          'started_at': datetime.datetime.now(datetime.timezone.utc).isoformat()}
start = time.perf_counter()
with (folder / (name + '.stdout.txt')).open('x') as stdout, (folder / (name + '.stderr.txt')).open('x') as stderr:
    try:
        process = subprocess.run(command, cwd=root, stdout=stdout, stderr=stderr)
        exit_code = process.returncode
    except OSError as exc:
        stderr.write(repr(exc) + '\n')
        exit_code = 127
record.update(exit_code=exit_code, elapsed_seconds=time.perf_counter()-start,
              finished_at=datetime.datetime.now(datetime.timezone.utc).isoformat())
with (folder / (name + '.command.json')).open('x') as output:
    json.dump(record, output, ensure_ascii=False, indent=2)
    output.write('\n')
print(json.dumps(record))
sys.exit(exit_code)
