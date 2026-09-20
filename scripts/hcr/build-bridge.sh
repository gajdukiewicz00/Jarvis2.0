#!/usr/bin/env bash
# Compile the exact current production classes; only third-party dependencies
# are taken from the normal llm-service Boot artifact. No stale app bytecode.
set -euo pipefail
HCR_REPO_ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)"
HCR_JAVA_BUILD="$HCR_REPO_ROOT/target/hcr/java"
HCR_BOOT_JAR="$HCR_REPO_ROOT/apps/llm-service/target/llm-service-1.0.0.jar"

if [[ ! -f "$HCR_BOOT_JAR" || "$HCR_REPO_ROOT/pom.xml" -nt "$HCR_BOOT_JAR" || "$HCR_REPO_ROOT/apps/llm-service/pom.xml" -nt "$HCR_BOOT_JAR" ]]; then
  mvn -f "$HCR_REPO_ROOT/pom.xml" -pl apps/llm-service -am -DskipTests package >&2
fi

python3 - "$HCR_REPO_ROOT" "$HCR_JAVA_BUILD" "$HCR_BOOT_JAR" <<'PY'
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import zipfile

root, build, boot = map(Path, sys.argv[1:])
classes = build / 'classes'
lib = build / 'lib'
classes.mkdir(parents=True, exist_ok=True)
lib.mkdir(parents=True, exist_ok=True)
dependencies = []
with zipfile.ZipFile(boot) as archive:
    for info in sorted(archive.infolist(), key=lambda entry: entry.filename):
        if info.filename.startswith('BOOT-INF/lib/') and info.filename.endswith('.jar'):
            # Jarvis application artifacts are never loaded as dependencies.
            name = Path(info.filename).name
            if name.startswith(('jarvis-common-', 'command-schema-', 'event-schema-')):
                continue
            target = lib / name
            data = archive.read(info)
            if not target.exists() or target.read_bytes() != data:
                target.write_bytes(data)
            dependencies.append(target)
if not dependencies:
    raise SystemExit(f'{boot} has no BOOT-INF/lib dependencies; run the Maven package command first')

lomboks = sorted((Path.home() / '.m2/repository/org/projectlombok/lombok').glob('*/*.jar'))
if not lomboks:
    raise SystemExit('Lombok processor missing in Maven cache; build llm-service with Maven first')
lombok = lomboks[-1]
sources = [
    root / 'scripts/hcr/JarvisBridge.java',
    root / 'apps/memory-service/src/main/java/org/jarvis/memory/service/ChunkingService.java',
    root / 'apps/llm-service/src/main/java/org/jarvis/llm/client/LlmClient.java',
    root / 'apps/llm-service/src/main/java/org/jarvis/llm/client/LlmProvider.java',
    root / 'apps/llm-service/src/main/java/org/jarvis/llm/dto/ChatMessageDto.java',
    root / 'apps/llm-service/src/main/java/org/jarvis/llm/dto/ChatResponseDto.java',
    root / 'apps/llm-service/src/main/java/org/jarvis/llm/model/Emotion.java',
]
compile_cp = os.pathsep.join(map(str, [*dependencies, lombok]))
subprocess.run(['javac', '--release', '21', '-encoding', 'UTF-8', '-cp', compile_cp,
                '-processorpath', str(lombok), '-d', str(classes), *map(str, sources)], check=True)
classpath = os.pathsep.join(map(str, [classes, *dependencies]))
(build / 'classpath.txt').write_text(classpath + '\n')
sha = lambda path: hashlib.sha256(path.read_bytes()).hexdigest()
metadata = {
    'source_sha256': {str(p.relative_to(root)): sha(p) for p in sources},
    'dependencies_sha256': {p.name: sha(p) for p in [*dependencies, lombok]},
    'java_version': subprocess.run(['java', '-version'], capture_output=True, text=True, check=True).stderr.strip(),
    'production_bytecode': 'compiled directly from the source_sha256 files; no Boot app classes loaded',
}
(build / 'build-manifest.json').write_text(json.dumps(metadata, ensure_ascii=False, indent=2) + '\n')
print(build / 'classpath.txt')
PY
