# Getting started

**A Long-Term Memory Retrieval Method for an AI Assistant Based on Hypothetical Semantic Classifications.**

The diploma contains Semantic, Classification and Hybrid. Jarvis supplies the existing Java/Spring platform, authentication, chunker, embedding worker and PostgreSQL infrastructure. There is no diploma frontend. This API indexes its own explicit synthetic/source records; it does not silently import private conversation history or Obsidian notes.

## Prerequisites

- JDK 21, Maven 3.8+, Python 3.10+, Docker with permission to run containers.
- PostgreSQL 16 with pgvector (the commands below use `pgvector/pgvector:pg16`).
- For **live model inference only**: the existing Ollama endpoint on `127.0.0.1:11434`, model `qwen3-coder:30b-16k` with digest in `scripts/hcr/protocol.json`; about 19 GB of model weights and adequate RAM/GPU. The existing `.venv-hcr` environment contains E5/PyTorch dependencies.
- Network access to download build/test dependencies on first installation. Automated CI uses deterministic HTTP model fixtures and saved real-model vectors; it needs no GPU or external model credentials.

Run every command from the repository root.

```bash
git clone --branch diploma/stage3-semantic-classification-hybrid \
  https://github.com/gajdukiewicz00/Jarvis2.0.git
cd Jarvis2.0
```

## Install test tools and verify the backend

```bash
python3 -m venv .venv-stage3
.venv-stage3/bin/python -m pip install -r scripts/stage3/requirements-test.txt
mvn -B -ntp -pl apps/memory-service,apps/llm-service -am clean verify -Pstage3
bash scripts/hcr/build-bridge.sh
.venv-stage3/bin/python scripts/stage3/validate_openapi.py
```

The Maven command builds the existing modules and their dependencies, runs their unit tests, starts an isolated Testcontainers PostgreSQL instance, executes real HTTP/security/SQL tests, writes HTML/XML reports, and enforces 70% line coverage on the entire new `org.jarvis.memory.hcr` package plus the reused `EmbeddingClient` and `ChunkingService`. Docker absence is a failure, not a successful skipped integration suite.

The `llm-service` module is built because the existing Python research adapter compiles its Java bridge against that module's libraries. Its application is not required for the diploma runtime.

## Isolated database for Python checks and the live demonstration

Use an unused container name and local port. Do not point these commands at production data.

```bash
docker run -d --name jarvis-stage3-demo-db \
  --label org.jarvis.purpose=stage3-synthetic \
  -e POSTGRES_DB=hcr_stage3 -e POSTGRES_USER=hcr \
  -e POSTGRES_PASSWORD=stage3_local_test_only \
  -p 127.0.0.1:15433:5432 pgvector/pgvector:pg16
docker exec jarvis-stage3-demo-db pg_isready -U hcr -d hcr_stage3
export HCR_TEST_DSN='postgresql://hcr:stage3_local_test_only@127.0.0.1:15433/hcr_stage3'
.venv-stage3/bin/python -m pytest scripts/hcr scripts/stage3/test_hcr_workflow.py \
  --cov=scripts/hcr --cov-config=scripts/stage3/coverage.ini \
  --cov-report=term-missing --cov-report=html --cov-report=xml \
  --junitxml=target/stage3/python-tests.xml
.venv-stage3/bin/python scripts/stage3/summarize.py --check --output target/stage3/summary.json
```

The password above is an intentionally public credential for a disposable loopback-only test database. It is not a production credential. If `pg_isready` reports startup in progress, wait and repeat it before testing. Subsequent sessions can use `docker start jarvis-stage3-demo-db`; do not replace a pre-existing container unless you know its contents.

## Model setup for live inference

The research model environment is already described in [the existing adapter guide](../../scripts/hcr/README.md). For a fresh installation, install the existing pinned requirements with `uv`:

```bash
uv venv .venv-hcr --python python3
uv pip install --python .venv-hcr/bin/python -r scripts/hcr/requirements.txt
uv pip install --python .venv-hcr/bin/python -r scripts/stage3/requirements-test.txt
HF_HUB_DISABLE_XET=1 .venv-hcr/bin/python - <<'PY'
import json
from huggingface_hub import snapshot_download
cfg = json.load(open('scripts/hcr/protocol.json'))['embedding']
print(snapshot_download(cfg['model_name'], revision=cfg['model_revision'],
    allow_patterns=['*.json', 'model.safetensors', 'sentencepiece.bpe.model', '1_Pooling/config.json']))
PY
curl --fail http://127.0.0.1:11434/api/tags
```

`qwen3-coder:30b-16k` is the repository's existing local Ollama definition, not an assumed downloadable public tag. Restore that exact model from the original research environment; its digest and decoding parameters are recorded in `scripts/hcr/protocol.json` and `docs/research/hcr/results/frozen-v2/runtime.json`. The launcher checks its digest and refuses a silent model substitution. A fresh download of this large local model was not required for the recorded verification; cached E5 and the existing pinned Ollama model were used. Automated tests remain reproducible without it.

## Run the real API

Create a local ignored environment file once. It keeps the service signing secret out of command-line arguments and git:

```bash
python3 - <<'PY'
import secrets
from pathlib import Path
path = Path('.env.stage3')
with path.open('x') as file:
    file.write('export SERVICE_JWT_SECRET=' + secrets.token_hex(32) + '\n')
    file.write('export SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:15433/hcr_stage3\n')
    file.write('export SPRING_DATASOURCE_USERNAME=hcr\n')
    file.write('export SPRING_DATASOURCE_PASSWORD=stage3_local_test_only\n')
path.chmod(0o600)
PY
source .env.stage3
.venv-hcr/bin/python scripts/stage3/run-local.py
```

The launcher starts the **existing** E5 worker on loopback port 15002 and the **existing** `memory-service` JAR on loopback port 18093. Flyway applies V1–V11 to this isolated DB. It disables unrelated Kafka listeners, Obsidian mirroring, expiry cleanup and trace export for the demonstration. No production deployment is changed. Press Ctrl-C to stop only these two child processes.

In another terminal:

```bash
source .env.stage3
curl --fail http://127.0.0.1:18093/memory/health
.venv-hcr/bin/python scripts/stage3/smoke_api.py \
  --output target/stage3/live-api-smoke.json
```

Choose a new output filename for repeated smoke runs: evidence files are never silently overwritten. The smoke uses a fresh owner ID and synthetic records, exercises all three modes, validates response schemas, checks ownership and invalid requests, updates a memory and rejects a stale update.

## Documentation and coverage

- [OpenAPI 3.0.3 specification](openapi.json), validated by `scripts/stage3/validate_openapi.py`.
- [Structured API reference](API_REFERENCE.md) and [step-by-step integration tutorial](INTEGRATION_TUTORIAL.md). These are the developer-accessible documentation format; no Swagger UI server is required. Import `openapi.json` into a compatible Swagger/OpenAPI viewer if desired.
- Fresh Java HTML: `apps/memory-service/target/site/jacoco-stage3/index.html`; XML: `jacoco.xml` in the same directory.
- Full memory-service HTML: `apps/memory-service/target/site/jacoco/index.html`.
- Python HTML: `target/stage3/python-coverage/index.html`; XML: `target/stage3/python-coverage.xml`.
- Preserved submission reports: [COVERAGE_REPORT](COVERAGE_REPORT/).

## Troubleshooting

| Symptom | Meaning / action |
|---|---|
| 403 before controller | Missing, invalid or expired `X-Service-Token`; generate a fresh five-minute token. A bare `X-User-Id` is not authentication. |
| 400 `INVALID_REQUEST` | Nonblank query/text required; mode is one of three lowercase names; `top_k` is an integer 1–5; updates require the current integer version. |
| 404 | Record does not exist for this authenticated owner. |
| 409 | ID already exists or update version is stale. Read the record and retry deliberately. |
| 502 `INVALID_MODEL_OUTPUT` | Classification JSON/model name or vector shape/values failed validation. There is no response repair or fallback. |
| 503 `DEPENDENCY_UNAVAILABLE` | Check local Ollama, E5 health and PostgreSQL. Hybrid fails if either component fails. |
| Testcontainers cannot connect | Start Docker and ensure socket access; integration tests must not be counted as passed when skipped. |
| Frozen-source mismatch | Preserve historical artifacts. Do not edit saved hashes to conceal a source change; create a separately labelled experiment. |
| Ports already used | Stop only your previous demo processes/container, or adapt the demo ports consistently. Never terminate unrelated Jarvis services. |

The API performs exact scans for a small experimental corpus. Large-corpus performance, LLM semantic correctness and improved retrieval quality are not inferred from passing API tests.
