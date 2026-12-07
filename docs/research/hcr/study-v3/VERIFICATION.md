# Verification evidence

All counts below come from executed local JUnit/coverage/JSON records. Tests with analytical vectors or model doubles validate deterministic logic/failure paths and are not the live experiment.

| Suite | Passed | Failed/errors | Skipped |
|---|---:|---:|---:|
| New study Python unit + real PostgreSQL integration | 79 | 0 | 0 |
| All historical HCR + study Python (includes those 79) | 136 | 0 | 0 |
| Existing memory-service Java unit | 313 | 0 | 0 |
| Existing memory-service Java integration/API/pgvector | 30 | 0 | 0 |
| Existing llm-service Java unit | 289 | 0 | 0 |

The non-overlapping listed total is **768 passed**, zero failures/errors/skips. This is not a claim about every Jarvis subsystem. The old desktop failures documented in Stage 3 were not modified or relabelled as passing. The scoped Maven reactor build succeeded; old OpenAPI and frozen-history checks also passed.

Evidence: [Python counts](evidence/python-test-summary.json), [Java counts](evidence/java-test-summary.json), [Python JUnit](evidence/all-python-tests.xml), [study JUnit](evidence/tests.xml), [Java JUnit](evidence/java-junit/), [build log](evidence/java-build.txt), [historical verification](evidence/historical-verification.json).

| Coverage scope | Covered / total executable lines | Percent |
|---|---:|---:|
| All new study production Python, including setup and measurement helpers; tests omitted | 775 / 1042 | 74.376200% |
| All `scripts/hcr` production Python, including new study; tests omitted | 1557 / 1951 | 79.805228% |
| Historical Java HCR API plus used EmbeddingClient/ChunkingService | 293 / 297 | 98.653199% |
| Entire memory-service Java | 2014 / 2165 | 93.025404% |

HTML/XML: [study HTML](evidence/coverage/python-study/index.html), [study XML](evidence/coverage/python-study.xml), [all HCR HTML](evidence/coverage/python-all/index.html), [all HCR XML](evidence/coverage/python-all.xml), [Java diploma HTML](evidence/coverage/java-diploma/index.html), [Java memory HTML](evidence/coverage/java-memory/index.html). No new whole-repository coverage figure is claimed. Both Python scopes have actual >=70% gates.

## Fresh-query latency (NFR01)

100 fixed main questions × three repeats per mode, 900 actual requests, concurrency one. Real Ollama generation, E5 encoding, PostgreSQL and original-source resolution are included. Model weights stay loaded; application query/result caches are bypassed and the embedder's per-text LRU is cleared before **every** encoding batch. Normal provider-side prefix/KV optimizations were not disabled; no stored completed query representation/answer is reused. The host was not reserved exclusively from all background OS/build activity. A POSIX wall deadline is 30 seconds; dedicated failure tests exercise timeout reporting. No real request timed out in this measurement.

| Mode | Successful / attempted | p50 seconds | p95 seconds | Maximum seconds | p95 <=15s |
|---|---:|---:|---:|---:|---|
| semantic | 300 / 300 | 0.027614 | 0.032320 | 0.050137 | PASS |
| classification | 300 / 300 | 0.692453 | 0.858367 | 1.107262 | PASS |
| hybrid | 300 / 300 | 0.636242 | 0.794710 | 1.053099 | PASS |

[Full measurement summary/environment](runs/main/latency-430c68b274ba44529a4452aeaa1d04e3/summary.json), [900 query-level JSON records](runs/main/latency-430c68b274ba44529a4452aeaa1d04e3/queries.json), [CSV](runs/main/latency-430c68b274ba44529a4452aeaa1d04e3/queries.csv), [measurement manifest](runs/main/latency-430c68b274ba44529a4452aeaa1d04e3/measurement-manifest.json), [call/token audit](evidence/fresh-latency-audit.json). Hardware includes NVIDIA RTX 5070 (12227 MiB); E5 runs on CPU with four threads. PostgreSQL 16.15 / pgvector 0.8.6; Ollama 0.33.1; Python 3.10.20. Full CPU/OS/Java/model settings are in the linked environment.

The earlier partial timing directory contains `INVALID_FOR_NFR01.json`; it is excluded because E5's text LRU was still active. The correction changed the measurement adapter only, not frozen quality data, labels, prompts, models or ranking. Fresh repeated quality scores are descriptive and are not substituted for the primary frozen comparison.

Cached SQL/RRF timing is reported separately in [cached-latency.json](evidence/cached-latency.json):

| Mode | Cached attempts | Cached p95 seconds |
|---|---:|---:|
| semantic | 300 | 0.007413 |
| classification | 300 | 0.014042 |
| hybrid | 300 | 0.015507 |

## CI and replay

Executed source-code CI: [new study checks](https://github.com/gajdukiewicz00/Jarvis2.0/actions/runs/47708339417) and [existing Stage 3](https://github.com/gajdukiewicz00/Jarvis2.0/actions/runs/47708339351), both successful at `0c2402a`. Their metadata is saved in `evidence/ci-study-code.json` and `evidence/ci-stage3-code.json`. The complete-artifact commit `964b2b2` passed [study CI with frozen-vector restoration and 300 actual searches](https://github.com/gajdukiewicz00/Jarvis2.0/actions/runs/47766445564) and [Stage 3 CI](https://github.com/gajdukiewicz00/Jarvis2.0/actions/runs/47766445570). Exact SHA/status/job metadata is in [ci-final.json](evidence/ci-final.json). The [remote replay comparison](evidence/ci-replay-comparison.json) confirms identical IDs, ranks, scores and metrics (maximum score difference zero); remote result files are preserved in [ci-replay](evidence/ci-replay/). A following metadata-only commit records these results; it does not change frozen production code/data.

The first new-workflow attempt failed at Docker startup because the Actions container-option parser did not preserve single quotes around the health command. Double quotes fixed it; that failed run is not counted as a pass. Local empty-database restoration and all three cached reruns also passed. CI replay uses frozen real-model artifacts; no remote live-model timing claim is made.
