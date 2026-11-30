# Stage 3 requirements checklist

Status refers to the three-mode diploma unless a row explicitly says whole repository. PASS means executed evidence exists; PARTIAL means a stated limitation remains. Overall: **PARTIALLY READY**.

| Requirement | Status | Evidence |
|---|---|---|
| Semantic implemented | PASS | Original-query/original-chunk cosine; actual API/SQL tests and [live smoke](TEST_RESULTS/live-api-smoke-final.json) |
| Classification implemented | PASS | Three classifications on both sides, all nine pairs, memory-level MAX; frozen parity and live smoke |
| Hybrid implemented | PASS | Both branches, equal-weight RRF k=60, top10 each/top5 final; hand-calculated and frozen parity tests |
| Source IDs/text, unique results, top_k and stable ties | PASS | API integration and ranking tests; [API reference](API_REFERENCE.md) |
| Updates and stale-classification removal | PASS | Atomic replacement, version conflict and rollback integration tests |
| Invalid input, model/embedding/DB errors | PASS | Strict DTO validation, unit provider failures, real DB failure/rollback; safe errors |
| API specification | PASS | [OpenAPI 3.0.3 JSON](openapi.json), 4 actual operations |
| API validation | PASS | [Validation output](TEST_RESULTS/openapi-validation.txt), CI gate |
| Request/response examples | PASS | 26 validated examples, all modes, recorded live responses |
| Status codes and errors | PASS | Specification and tested 400/403/404/409/502/503 paths |
| Getting Started | PASS | [Guide](GETTING_STARTED.md); lean installation, build/test/runtime commands executed; fresh large-model installation limitation disclosed |
| Integration tutorial | PASS | [Tutorial](INTEGRATION_TUTORIAL.md), executable smoke: 10 successful HTTP checks |
| Developer-accessible documentation | PASS | Structured Markdown in repository; Swagger UI alternative not required or claimed |
| Unit tests | PASS | 313 memory-service tests including 31 diploma tests; Python logic/edge/error tests |
| Integration tests | PASS | 30 Java tests with real HTTP/PostgreSQL; 7 Python real-DB tests and real Java bridge |
| Authorization tests if applicable | PASS | Missing/forged/expired tokens, authenticated owner isolation; trusted service delegation documented |
| UI tests if applicable | NOT APPLICABLE to diploma; PARTIAL for platform | No diploma frontend. Existing desktop suite ran with 5 failures, disclosed separately |
| Coverage >=70% for diploma | PASS | Java 98.6531986532%; Python 85.3685368537%; independent enforced gates |
| Coverage >=70% for entire repository if required | PARTIAL | 23 Maven modules 81.3129602225%; all-language percentage not measured |
| Coverage report | PASS | [HTML/XML reports](COVERAGE_REPORT/), exact counters and scopes |
| Tests in CI | PASS for scoped suites | [Actual GitHub execution](TEST_RESULTS/CI.md); unit, integration, OpenAPI, gates and artifacts |
| All unrelated Jarvis tests pass | PARTIAL | Full reactor: 6121 passed, 5 failed, 13 skipped; [failures](TEST_RESULTS/reactor-summary.json) |
| Preserve existing work and frozen protocol | PASS | Existing algorithms/artifacts unchanged; desktop/audit local edits excluded from commits |
| Expert materials and email | PASS | This directory, [email draft](SUBMISSION_EMAIL.md), [Russian report](FINAL_REPORT_RU.md) |

The reviewer must decide whether the university's unstated coverage and UI/test boundaries extend beyond the diploma. The evidence does not silently assume that a passing scoped pipeline means all Jarvis functionality passes.
