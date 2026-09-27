"""Check current HCR document links, Bash syntax, result tables and preservation.

Standard library only. Run from any directory. Optional --output exclusively
creates a new report; no model or database calls and no document edits.
"""
import argparse
from fractions import Fraction
import hashlib
import json
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET
from urllib.parse import unquote

ROOT = Path(__file__).resolve().parents[6]
HERE = Path(__file__).resolve().parent
DOCS = ROOT / 'docs/research/hcr'
read = lambda path: json.loads(path.read_text())
sha = lambda path: hashlib.sha256(path.read_bytes()).hexdigest()


def anchors(text):
    found = set(re.findall(r'<a\s+id="([^"]+)"', text))
    used = {}
    for heading in re.findall(r'^#{1,6}\s+(.+)$', text, re.M):
        heading = re.sub(r'<[^>]*>', '', heading).lower()
        anchor = re.sub(r'[^\w\- ]', '', heading).replace(' ', '-')
        count = used.get(anchor, 0)
        used[anchor] = count + 1
        found.add(anchor if count == 0 else f'{anchor}-{count}')
    return found


def numeric_rows(path):
    return [line.strip().strip('|').split('|') for line in path.read_text().splitlines()
            if re.match(r'^\| (?:Semantic|Classification|Hybrid) \| [135] \|', line)]


def check():
    files = sorted(DOCS.glob('*.md')) + [ROOT / 'scripts/hcr/README.md']
    links, shell_blocks = 0, 0
    for file in files:
        text = file.read_text()
        for block in re.findall(r'```bash\n(.*?)\n```', text, re.S):
            subprocess.run(['bash', '-n'], input=block, text=True, check=True)
            shell_blocks += 1
        for href in re.findall(r'\[[^\]]+\]\(([^)]+)\)', text):
            if re.match(r'\w+://', href):
                continue
            target, _, anchor = unquote(href.strip('<>')).partition('#')
            resolved = (file.parent / target).resolve() if target else file
            assert resolved.exists(), (file.name, href)
            if anchor and resolved.suffix == '.md':
                assert anchor in anchors(resolved.read_text()), (file.name, href, 'anchor')
            links += 1
    reference = read(DOCS / 'results/run-v2/metrics.json')['by_mode']
    measured = 0
    # Complete tables: original, fresh 19 September, fresh 20 September.
    sources = ['run-v2', 'verification-20260919/runtime/fresh-run',
               'verification-20260920-runtime/fresh-run']
    rows = numeric_rows(DOCS / 'final-report.md')
    assert len(rows) == 27, len(rows)
    for index, source in enumerate(sources):
        saved = read(DOCS / 'results' / source / 'metrics.json')['by_mode']
        for row in rows[index * 9:(index + 1) * 9]:
            mode, k, *values = [cell.strip() for cell in row]
            expected = saved[mode.lower()]['overall']['metrics'][k]
            assert values == [f'{expected[key]:.4f}' for key in ('hit', 'recall', 'mrr')], row
            measured += 3
    rows = numeric_rows(DOCS / 'demo-guide.md')
    assert len(rows) == 9
    for row in rows:
        mode, k, *values = [cell.strip() for cell in row]
        assert values == [f"{reference[mode.lower()]['overall']['metrics'][k][m]:.4f}" for m in ('hit', 'recall', 'mrr')]
        measured += 3
    categories = {'Прямой факт': 'direct_fact', 'Перефразирование': 'paraphrase',
                  'Идентификатор': 'identifier', 'Похожие записи': 'similar_records',
                  'Несколько записей': 'multi_memory'}
    for line in (DOCS / 'final-report.md').read_text().splitlines():
        if not line.startswith('|'):
            continue
        row = [cell.strip() for cell in line.strip('|').split('|')]
        if row[0] in categories:
            assert row[1:] == [f"{reference[m]['by_category'][categories[row[0]]]['metrics']['3']['recall']:.4f}"
                               for m in ('semantic', 'classification', 'hybrid')]
            measured += 3
    for line in (DOCS / 'README.md').read_text().splitlines():
        row = [cell.strip() for cell in line.strip('|').split('|')]
        if row[0] not in ('Semantic', 'Classification', 'Hybrid'):
            continue
        saved = reference[row[0].lower()]['overall']['metrics']
        assert row[1:] == [f'{saved[k][metric]:.4f}' for k, metric in
                           [('1', 'hit'), ('1', 'recall'), ('3', 'mrr'), ('5', 'recall')]]
        measured += 4
    fresh = read(DOCS / 'results/verification-20260920-runtime/fresh-run/metrics.json')['by_mode']
    for line in (DOCS / 'verification-report.md').read_text().splitlines():
        if not re.match(r'^\| (semantic|classification|hybrid) \| [135] \|', line):
            continue
        mode, k, original, repeated = [cell.strip() for cell in line.strip('|').split('|')]
        for printed, source in [(original, reference), (repeated, fresh)]:
            assert printed.split(' / ') == [f"{source[mode]['overall']['metrics'][k][m]:.4f}" for m in ('hit', 'recall', 'mrr')]
            measured += 3
    main_rows = read(DOCS / 'results/run-v2/rankings.json')
    for line in (DOCS / 'defense-notes.md').read_text().splitlines():
        if not re.match(r'^\| (Semantic|Classification|Hybrid) \| m', line):
            continue
        mode, ids, *values = [cell.strip() for cell in line.strip('|').split('|')]
        row = next(row for row in main_rows if row['mode'] == mode.lower() and row['query_id'] == 'q13')
        assert ids.split(', ') == [item['memory_id'] for item in row['results'][:3]]
        expected = next(row for row in reference[mode.lower()]['per_query'] if row['query_id'] == 'q13')['metrics']['3']
        assert all(abs(float(Fraction(value)) - expected[key]) <= 1e-12 for value, key in zip(values, ('hit', 'recall', 'mrr')))
        measured += 3
    test_folder = DOCS / 'results/verification-20260920-runtime'
    totals = dict.fromkeys(('tests', 'failures', 'errors', 'skipped'), 0)
    for path in (test_folder / 'java-test-reports').glob('TEST-*.xml'):
        suite = ET.parse(path).getroot()
        for key in totals:
            totals[key] += int(suite.attrib.get(key, 0))
    assert totals == {'tests': 46, 'failures': 0, 'errors': 0, 'skipped': 0}
    python_log = (test_folder / '02-prototype-tests.stderr.txt').read_text()
    assert re.search(r'Ran 39 tests', python_log) and re.search(r'^OK\s*$', python_log, re.M)
    preserved = read(HERE / 'preservation-baseline.json')['sha256']
    for name, expected in preserved.items():
        assert sha(ROOT / name) == expected, ('changed pre-existing file', name)
    manifest = read(DOCS / 'results/frozen-v2/manifest.json')
    for name, expected in manifest['sources'].items():
        assert sha(ROOT / name) == expected, ('changed frozen source', name)
    commands = []
    for marker in ('guarded-start', 'short-demo', 'offline'):
        script = re.search(r'<!-- hcr-command: ' + marker + r' -->\s*```bash\n(.*?)\n```',
                           (DOCS / 'demo-guide.md').read_text(), re.S).group(1) + '\n'
        assert script == (HERE / marker / 'commands.sh').read_text(), ('changed executed block', marker)
        assert read(HERE / marker / 'command.json')['exit_code'] == 0
        commands.append(marker)
    cli = []
    for program, subcommands in [('run.py', ('freeze', 'prepare', 'evaluate', 'recompute', 'smoke')),
                                  ('present.py', ('example', 'results', 'metrics'))]:
        for command in subcommands:
            subprocess.run(['python3', str(ROOT / 'scripts/hcr' / program), command, '--help'],
                           check=True, capture_output=True, text=True)
            cli.append(f'{program} {command} --help')
    subprocess.run(['git', 'diff', '--check', '--', 'docs/research/hcr', 'scripts/hcr'], cwd=ROOT, check=True)
    return {'status': 'PASS', 'documents': len(files), 'relative_links_and_anchors_checked': links,
            'bash_blocks_syntax_checked': shell_blocks, 'table_values_compared': measured,
            'original_result_files_preserved': sum(name.startswith('docs/research/hcr/results/') for name in preserved),
            'unrelated_user_files_preserved': sum(not name.startswith(('docs/research/hcr/', 'scripts/hcr/')) for name in preserved),
            'frozen_v2_source_files_preserved': len(manifest['sources']),
            'executed_demo_blocks_unchanged': commands, 'cli_help_passed': cli,
            'historical_java_test_xml_counts': totals, 'historical_python_log': 'Ran 39 tests; OK',
            'scope': 'Current top-level HCR Markdown and scripts README; archived evidence retains historical text'}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path)
    args = parser.parse_args()
    report = check()
    if args.output:
        with args.output.open('x') as handle:
            json.dump(report, handle, ensure_ascii=False, indent=2)
            handle.write('\n')
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == '__main__':
    main()
