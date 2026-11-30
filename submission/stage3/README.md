# Stage 3 expert submission

**A Long-Term Memory Retrieval Method for an AI Assistant Based on Hypothetical Semantic Classifications.**
Student: **Denis Hajdukiewicz**. Verification: 26–27 November 2026.

The diploma covers **Semantic, Classification and Hybrid only**. Jarvis is the existing experimental platform. Semantic compares the original query with original memory chunks. Classification compares three query classifications with three stored memory classifications, taking the maximum of all nine cosine similarities. Hybrid combines the two top-10 lists with equal-weight reciprocal rank fusion, `1/(60 + rank)`. Both cosine branches use a 0.5 threshold; final results contain up to five unique source records, with deterministic ID tie-breaking. The frozen research protocol is preserved.

**Overall status: PARTIALLY READY.** The scoped API, database integration, tests, documentation and coverage gates pass. The broader local Maven reactor has five desktop test failures and thirteen skipped tests; no claim of a fully passing Jarvis repository is made. The entire multilingual repository does not have a single measured coverage percentage.

| Evidence | Recorded result |
|---|---|
| memory-service unit tests | 313 passed, including 31 new diploma tests |
| memory-service integration tests | 30 passed: 24 new API tests and 6 existing database/startup tests |
| Python research tests | 57 passed, including all 39 pre-existing tests |
| Live Ollama + E5 + PostgreSQL API smoke | 10 successful assertions across all three modes, persistence, errors and isolation |
| Diploma Java line coverage | 293/297 = **98.6531986532%** |
| Research Python line coverage | 776/909 = **85.3685368537%** |
| Full memory-service line coverage | 2014/2165 = **93.0254041570%** |
| All 23 Maven modules, local working tree | 45606/56087 = **81.3129602225%**; excludes Python services and Android/Gradle |
| OpenAPI validation | OpenAPI 3.0.3; 4 operations; 26 examples; implemented routes match |

The 31 diploma unit tests are part of the 313 module tests. The memory-service and Python suites together executed **400 tests, all passed**, with no skips. Broader reactor outcomes are separate.

Start with [Getting Started](GETTING_STARTED.md): JDK 21, Maven 3.8+, Python 3.10+ and Docker are required. Live inference additionally requires the pinned local Ollama model and E5 cache; CI needs no GPU or model credentials. The local API URL is `http://127.0.0.1:18093`.

```bash
mvn -B -ntp -pl apps/memory-service,apps/llm-service -am clean verify -Pstage3
bash scripts/hcr/build-bridge.sh
# After installing requirements and exporting HCR_TEST_DSN as documented:
.venv-stage3/bin/python -m pytest scripts/hcr scripts/stage3/test_hcr_workflow.py \
  --cov=scripts/hcr --cov-config=scripts/stage3/coverage.ini \
  --cov-report=term-missing --cov-report=html --cov-report=xml \
  --junitxml=target/stage3/python-tests.xml
.venv-stage3/bin/python scripts/stage3/validate_openapi.py
.venv-stage3/bin/python scripts/stage3/summarize.py --check --output target/stage3/summary.json
```

Java and Python enforce 70% independently. The summary gate rejects skipped required suites.

- [Expert summary](EXPERT_SUMMARY.md), [requirements checklist](REQUIREMENTS_CHECKLIST.md), [initial audit](AUDIT.md).
- [OpenAPI specification](openapi.json), [API reference](API_REFERENCE.md), [API evidence](API_DOCUMENTATION_EVIDENCE.md).
- [Integration tutorial with all three requests](INTEGRATION_TUTORIAL.md), [automated test evidence](AUTOMATED_TESTS_EVIDENCE.md).
- [Java HTML](COVERAGE_REPORT/java/index.html), [Java XML](COVERAGE_REPORT/java/jacoco.xml), [Python HTML](COVERAGE_REPORT/python/index.html), [Python XML](COVERAGE_REPORT/python/coverage.xml).
- [Test outcomes](TEST_RESULTS/), [CI evidence](TEST_RESULTS/CI.md).
- [English submission email](SUBMISSION_EMAIL.md), [Russian report](FINAL_REPORT_RU.md), [changed files](CHANGED_FILES.md).

Structured Markdown is the developer-accessible API documentation format. No Swagger UI deployment is claimed. Open coverage HTML locally or download the CI artifact; GitHub's source viewer does not execute report HTML.

Repository branch: [diploma/stage3-semantic-classification-hybrid](https://github.com/gajdukiewicz00/Jarvis2.0/tree/diploma/stage3-semantic-classification-hybrid). This branch contains the submission; the default branch need not contain it.
