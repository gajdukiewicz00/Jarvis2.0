# Expert summary

**Title:** A Long-Term Memory Retrieval Method for an AI Assistant Based on Hypothetical Semantic Classifications.
**Student:** Denis Hajdukiewicz.
**Criteria:** API Documentation; Automated Tests.

The defended modes are **Semantic, Classification and Hybrid**. Jarvis supplies infrastructure. Its desktop, voice, agents and unrelated memory features are outside this work. The submitted student spelling follows the student's instruction; no authoritative university name record was found in the repository.

The existing research adapter already implemented all three algorithms, a frozen protocol, synthetic benchmark, saved model representations and evaluation scripts. It lacked a backend interface for those exact algorithms, a scoped OpenAPI contract and a reproducible Stage 3 CI gate. A small package in the existing memory-service now exposes the three modes with owner-isolated source records, atomic representation replacement, optimistic update versions and safe errors. It reuses the platform's chunker, embedding client, authentication and PostgreSQL. No new backend, frontend or retrieval mode was introduced.

Algorithm preservation is checked against all **15 frozen queries × 3 modes** using actual HTTP and pgvector, including original IDs/text and scores within `2e-6`. Separate hand-calculated cases verify all nine classification pairs, aggregation before LIMIT, equal-score ordering and RRF. Live inference used the pinned Ollama and E5 models, with ten successful HTTP assertions. This demonstrates execution, not a new claim of better retrieval quality.

Local results: **313 memory-service unit tests, 30 integration tests and 57 Python tests passed; zero failures/errors/skips**. The 31 new Java unit tests are included in 313; 24 new API integration tests are included in 30. Coverage is **98.6531986532%** for the entire diploma Java package plus reused embedding/chunking classes, and **85.3685368537%** for all production Python files under `scripts/hcr`. Both 70% gates pass. Full memory-service coverage is **93.0254041570%**. Actual successful GitHub execution and artifacts are in [CI evidence](TEST_RESULTS/CI.md).

OpenAPI 3.0.3 validation passed for **4 operations and 26 examples**, covering requests, responses, authentication, validation, status codes and errors. [Getting Started](GETTING_STARTED.md), the [API reference](API_REFERENCE.md) and the [integration tutorial](INTEGRATION_TUTORIAL.md) are the structured Markdown documentation.

**Overall status: PARTIALLY READY.** The scoped requirements have executable evidence. Remaining limitations:

- Full local Maven reactor: 6139 unit/UI tests, 6121 passed, 5 failed, 13 skipped. All failures are in desktop, which already had unrelated local edits. Their cause has not been attributed to this patch; that requires a separate desktop investigation. Failures are preserved, not counted as PASS.
- Coverage of all 23 Maven modules is **81.3129602225%** (45606/56087). This covers Java/JVM Kotlin, not all Python services or Android/Gradle. A whole multilingual repository claim is unavailable. If the university applies its threshold or all-tests requirement to the entire Jarvis platform, additional work outside this diploma scope is necessary.
- Live inference elsewhere requires the exact existing local Ollama model. Automated tests use identified model fixtures and frozen real vectors and run without that large model. Fresh acquisition of the local model definition was not verified.
- No diploma frontend exists; UI testing is not applicable to the diploma API. The repository's separate desktop frontend and its failures remain disclosed.

To verify, follow [README](README.md), run its commands, inspect [test XML and summaries](TEST_RESULTS/), open [coverage reports](COVERAGE_REPORT/), and compare the [checklist](REQUIREMENTS_CHECKLIST.md). Historical artifacts and unrelated desktop work were not modified or included in the Stage 3 commits.
