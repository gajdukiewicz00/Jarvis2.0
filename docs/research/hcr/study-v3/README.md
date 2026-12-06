# HCR: main experimental study

**Development and Experimental Evaluation of a Retrieval Method for AI Assistant Long Term Memory Based on Hypothetical Semantic Classifications.** Denis Hajdukiewicz; supervisor Natalia Fishchukova.

This study extends the existing Jarvis research adapter. The three modes are **Semantic**, **Classification**, and **Hybrid** (`fusion` is a CLI alias). Jarvis supplies its existing Java chunker/LLM client and Python E5 embedder. Historical Stage 3 API and research evidence remain under `submission/stage3/` and `docs/research/hcr/results/`; their candidate depth 10 is not this BA study's depth 20.

Read [audit and conflicts](AUDIT.md), [data/review/retention policy](RETENTION_AND_REVIEW.md), the final `RESEARCH_REPORT.md`, and `REQUIREMENTS.md`. Human annotation review is pending; numerical results are preliminary until that review. The corpus contains invented facts only.

## Environment and setup

Linux/POSIX (the query deadline uses SIGALRM), Java 21, Maven, Python 3.10 for the existing local ML stack, Docker, local Ollama and cached E5 weights. PostgreSQL uses `pgvector/pgvector:pg16`; actual image/version and hardware are recorded in the run manifest. No paid provider is used. Use a disposable local DB whose name starts with `hcr_`.

Run the build **before** long study processes; `clean` removes compiled bridge files. Private credentials are outside build outputs.

```bash
mvn -B -ntp -pl apps/memory-service,apps/llm-service -am clean verify -Pstage3
bash scripts/hcr/build-bridge.sh
.venv-hcr/bin/python -m scripts.hcr.study.local_setup
```

This machine reused its existing `.venv-hcr` and model cache. For a fresh machine, create that Python 3.10 environment and install `scripts/hcr/requirements.txt` with uv/pip before the commands above. This run does not claim a fresh OS/model installation test. The old `scripts/hcr/setup.sh` additionally starts the historical pilot database and is unnecessary for v3.

A matching local Ollama tag must already be installed: `qwen3-coder:30b-16k`, digest `e97f2035e1a9b0f93f8a5440ddda8b037a7cf2f1efd7f3434e803d006261103e`. The adapter rejects another digest; do not silently substitute a model. E5 is `intfloat/multilingual-e5-small`, revision `614241f622f53c4eeff9890bdc4f31cfecc418b3`, 384 dimensions. Model downloads/setup on a different machine are prerequisites, not a claim that the entire environment was freshly installed there.

`local_setup` creates only `jarvis-hcr-study-v3`, on `127.0.0.1:15434`, and stores generated credentials in ignored `.hcr-study-private/runtime.json` with mode 0600. It preserves an existing container. Alternatively set `HCR_STUDY_DSN` and `HCR_NAMESPACE_TOKEN` using the placeholder-only `scripts/hcr/study/.env.example`. The operator owns the database; namespace capabilities protect CLI operations, not against that administrator.

## Reproduce the frozen comparison

The submission includes actual model-generated descriptions/vectors. Restoration checks hashes and never regenerates them:

```bash
.venv-hcr/bin/python -m scripts.hcr.study.replay --namespace main
.venv-hcr/bin/python -m scripts.hcr.study.cli evaluate --namespace main
.venv-hcr/bin/python -m scripts.hcr.study.cli rerun --namespace main
```

Restoration requires the same production source hashes and an empty or identical isolated namespace. It rejects conflicting records and invalidated snapshots. Three reruns reuse representations but execute real SQL/source resolution each time. They are repeatability checks, not 300 extra independent questions.

## Full live preparation path

The recorded live experiment followed this order. The checked-in `runs/*/frozen-manifest.json` files must not be overwritten. For a new experiment use a new output root through `--work-dir`, plus a separate isolated database; retain the fixed data unless explicitly versioning a new study.

```bash
# Existing synthetic JSON is checked in; do not regenerate over it.
.venv-hcr/bin/python -m scripts.hcr.study.cli import --namespace pilot
.venv-hcr/bin/python -m scripts.hcr.study.cli index --namespace pilot
.venv-hcr/bin/python -m scripts.hcr.study.cli prepare --namespace pilot
.venv-hcr/bin/python -m scripts.hcr.study.cli freeze --namespace pilot
.venv-hcr/bin/python -m scripts.hcr.study.cli evaluate --namespace pilot

# Only after pilot validation and preregistration:
.venv-hcr/bin/python -m scripts.hcr.study.cli import --namespace main
.venv-hcr/bin/python -m scripts.hcr.study.cli index --namespace main
.venv-hcr/bin/python -m scripts.hcr.study.cli prepare --namespace main
.venv-hcr/bin/python -m scripts.hcr.study.cli freeze --namespace main
.venv-hcr/bin/python -m scripts.hcr.study.cli evaluate --namespace main
.venv-hcr/bin/python -m scripts.hcr.study.cli rerun --namespace main
.venv-hcr/bin/python -m scripts.hcr.study.fresh_latency
```

Import validates complete IDs and namespace and rejects changed duplicates. Re-importing identical rows is safe. Index failures remain visible and block freezing. Query-provider failures are retained and score zero for the affected requested modes; Semantic is never passed off as a successful Classification/Hybrid result. `fresh_latency` performs **100 questions × three repeats × three modes**, bypassing query/result caches **and clearing the production embedder's text LRU before every embedding batch**. It measures generation, actual encoding, SQL and source resolution. Model weights stay loaded, concurrency is one. Timeout is 30 seconds; p95 target is 15 seconds, evaluated rather than assumed. The original CLI `latency` diagnostic alone retains the embedder LRU and is not the NFR01 command.

## Search, inspect, export

```bash
.venv-hcr/bin/python -m scripts.hcr.study.cli search --namespace main --mode semantic --query 'Where is the signed launch checklist kept for the Aster project?'
.venv-hcr/bin/python -m scripts.hcr.study.cli search --namespace main --mode classification --query 'Where is the signed launch checklist kept for the Aster project?'
.venv-hcr/bin/python -m scripts.hcr.study.cli search --namespace main --mode hybrid --query 'Where is the signed launch checklist kept for the Aster project?'
.venv-hcr/bin/python -m scripts.hcr.study.cli evidence --namespace main --memory-id main-s01-m5
.venv-hcr/bin/python -m scripts.hcr.study.cli export --namespace main --output /tmp/hcr-main-source-export.json
```

Each result includes original ID/text, rank/score, component candidates, and the best matching description pair where applicable. Gold labels are read only by the evaluator, never by the retrieval engine or model adapter. Quality exports are JSON and CSV per question/mode; missing results and errors remain in denominators.

Deletion changes the active dataset and invalidates snapshots. Demonstrate it only in a disposable namespace such as `checks_a`, using the actual lifecycle verifier:

```bash
.venv-hcr/bin/python -m scripts.hcr.study.verify_runtime
```

This script runs twenty cross-namespace denials, deletion/DB/cache/search checks, and an agent-timed three-source live import→query→export walkthrough. It refuses to overwrite an existing receipt. Archived exports/backups remain subject to a separate policy.

## Tests and reports

```bash
python3 -m venv .venv-stage3
.venv-stage3/bin/python -m pip install -r scripts/stage3/requirements-test.txt
.venv-stage3/bin/python -m pytest scripts/hcr/study \
  --cov=scripts/hcr/study --cov-config=scripts/hcr/study/coverage.ini \
  --cov-report=term-missing --cov-report=html --cov-report=xml \
  --junitxml=target/hcr-study/tests.xml
```

Real DB tests use the private local runtime file or `HCR_TEST_DSN`. Without a database they explicitly skip; a skipped suite is not evidence of DB correctness. Model doubles are labelled in tests and used for deterministic orchestration/failure checks. The submitted live experiment uses real model vectors and PostgreSQL. All study production Python, including setup/measurement helpers, is in the coverage denominator; only tests are omitted.

Existing Stage 3 workflow also discovers these tests. `.github/workflows/hcr-study.yml` adds a separate study coverage gate. Running code in CI with analytical vectors does not establish live-model quality or fresh latency.

The two-hour dependency observation was run with:

```bash
.venv-hcr/bin/python -m scripts.hcr.study.health_session \
  --output /tmp/hcr-new-health-session.jsonl
```

The default is 100 actual samples over 7200 seconds, checking real PostgreSQL cosine SQL and the pinned Ollama model's availability. It does not simulate time or claim a production availability SLA.
