# Automated tests evidence

Results were executed on 26–27 November 2026. [summary.json](TEST_RESULTS/summary.json) is generated from actual JUnit/JaCoCo/coverage XML. Counts are test invocations, including parameterized cases, not methods or assertions.

| Suite | Passed | Failed/errors | Skipped | Evidence |
|---|---:|---:|---:|---|
| All memory-service unit tests | 313 | 0 | 0 | [JUnit](TEST_RESULTS/java-unit/) |
| New diploma Java unit tests (subset of 313) | 31 | 0 | 0 | `org.jarvis.memory.hcr.*Test` |
| Diploma API integration tests | 24 | 0 | 0 | [HcrApiIntegrationTest XML](TEST_RESULTS/java-integration/TEST-org.jarvis.memory.hcr.HcrApiIntegrationTest.xml) |
| Existing DB/startup integration tests | 6 | 0 | 0 | [Integration XML](TEST_RESULTS/java-integration/) |
| Python research tests, existing and added | 57 | 0 | 0 | [JUnit XML](TEST_RESULTS/python-tests.xml) |
| Separate live inference smoke | 10 HTTP checks | 0 | 0 | [Live evidence](TEST_RESULTS/live-api-smoke-final.json) |

The non-overlapping memory-service and Python total is **400 passed** (313 + 30 + 57). Of the Python tests, 7 use real PostgreSQL and 1 invokes the real compiled Java chunking bridge; the remaining 49 cover logic, validation, evidence integrity and orchestration. All 39 original Python tests were preserved and executed; 18 were added. Live smoke calls are not added to JUnit totals.

## Test inventory

| Test class/file | Checks |
|---|---|
| `ClassificationClientTest` (17) | Frozen prompts/schema/decoding; three distinct strings; invalid counts/types; duplicate JSON keys; trailing JSON; wrong model; HTTP/connection failures |
| `HcrEmbeddingsTest` (3) | Query/passage roles, vector count/dimension, finite nonzero values, provider failure |
| `HcrRankingTest` (5) | Manual RRF, duplicates, deterministic ties, top-k, top10 candidate cap, empty branches, invalid scores |
| `HcrServiceTest` (5) | Real orchestration, mode-specific embeddings/classifications, source chunk fallback, updates/stale versions, no partial Hybrid fallback |
| `HcrExceptionHandlerTest` (1) | Safe 503 on transaction/DB connection acquisition failure |
| `HcrApiIntegrationTest` (24) | Full HTTP/security/Flyway/pgvector, all modes, persistence, empty results, all nine cosine pairs, aggregation before LIMIT, original IDs/text, ranks, owner isolation, invalid/expired/forged tokens, strict input validation, atomic updates, stale representations removed, rollback, DB error, all 45 frozen rankings |
| Four existing DB/startup classes (6) | Legacy vector search/notes, shared-schema startup, unavailable dependencies; Kafka disabled in test configuration only |
| Existing `scripts/hcr/test_*.py` and new `scripts/stage3/test_hcr_workflow.py` | Algorithms/metrics, SQL threshold/ranking, provenance/hash guards, cache prepare/resume, invalid model metadata, CLI presentation, actual Java bridge, frozen SQL replay, failure diagnostics |

Java integration uses **real PostgreSQL/pgvector through Testcontainers and a real random-port Spring HTTP server**. Only external LLM/embedding providers are controlled HTTP fixtures. Frozen replay uses saved real model vectors. Unit mocks isolate external boundaries. Live smoke separately verifies actual Ollama and E5 inference. Fixture runs are not labelled as live model tests.

The first legacy DB test attempt exposed an unrelated Kafka startup dependency. Test-only configuration disables listeners/admin and limits producer metadata waits; all six existing checks then pass with actual DB assertions intact. [Initial failure evidence](TEST_RESULTS/legacy-integration-before-fix.txt) is retained. Production Kafka settings are unchanged.

## Coverage boundaries

| Scope | Covered/total executable lines | Coverage | Gate |
|---|---:|---:|---|
| Entire `org.jarvis.memory.hcr` + reused `EmbeddingClient*`, `ChunkingService*` | 293/297 | **98.6531986532%** | JaCoCo LINE >=70%, PASS |
| All production Python under `scripts/hcr` | 776/909 | **85.3685368537%** | coverage.py >=70%, PASS |
| Entire memory-service | 2014/2165 | **93.0254041570%** | Measured separately |
| All 23 Maven modules, Java/JVM Kotlin | 45606/56087 | **81.3129602225%** | Local measurement; includes desktop failures |
| Entire multilingual repository | Not measured | N/A | Other Python services and Android/Gradle also exist |

Java diploma branch coverage: 138/157 = **87.89808917197%**. The enforced metric is lines. Scope includes controllers, DTOs, clients, exceptions, services, repository SQL call sites and ranking; no difficult diploma class is excluded. JaCoCo applies its normal generated-code filters. Python includes `adapter.py`, `classification.py`, `metrics.py`, `present.py`, `ranking.py`, `run.py`, `verify_saved_results.py`; only test files are omitted. This is not coverage of the E5 worker or other Python services. Test/dev helpers in `scripts/stage3` are not production retrieval modules.

The broader number sums counters across 23 XML reports, rather than averaging percentages. It follows a clean reactor and scoped rechecks; desktop's report was explicitly generated after its test failure. See [reactor summary](TEST_RESULTS/reactor-summary.json) and [module XML](COVERAGE_REPORT/reactor/). This local working tree included pre-existing desktop edits, not included in the Stage 3 commits.

If the university's 70% condition applies to **every** language/module of Jarvis, full compliance remains unverified. Both diploma languages and the JVM aggregate exceed 70%; neither replaces the unknown whole-repository figure.

## Commands, reports and CI

Follow [Getting Started](GETTING_STARTED.md) for dependencies/isolated DB, then run [README commands](README.md). `mvn ... verify -Pstage3` builds, runs unit/integration tests and enforces the Java gate. pytest enforces the Python gate. `summarize.py --check` rejects missing, failed or skipped required suites. [CI evidence](TEST_RESULTS/CI.md) identifies an actual successful GitHub run and artifact; workflow: [.github/workflows/stage3.yml](../../.github/workflows/stage3.yml).

Fresh Java reports: `apps/memory-service/target/site/jacoco-stage3/{index.html,jacoco.xml}`. Python: `target/stage3/python-coverage/index.html` and `target/stage3/python-coverage.xml`. Preserved [Java HTML](COVERAGE_REPORT/java/index.html), [Java XML](COVERAGE_REPORT/java/jacoco.xml), [Python HTML](COVERAGE_REPORT/python/index.html), [Python XML](COVERAGE_REPORT/python/coverage.xml) are included. JUnit copies remove runtime properties and ephemeral generated Spring passwords; outcomes and counters are unchanged. `collect_evidence.py` performs the sanitization.

The full `mvn -B -ntp -fae clean verify -Pstage3` result is **FAIL**: 6139 unit/UI tests, 6121 passed, 5 desktop failures, 13 skips, no errors. The scoped rerun succeeds. Failure names/messages are retained in [reactor-summary.json](TEST_RESULTS/reactor-summary.json), with [Maven outcomes](TEST_RESULTS/full-reactor.txt). The diploma API has no frontend; a new UI suite is not applicable. Existing platform UI failures remain disclosed.
