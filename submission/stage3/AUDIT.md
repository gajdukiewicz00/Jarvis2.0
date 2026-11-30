# Initial audit — 26 November 2026

Scope: **A Long-Term Memory Retrieval Method for an AI Assistant Based on Hypothetical Semantic Classifications**. Only Semantic, Classification and Hybrid. Student spelling supplied for submission: Denis Hajdukiewicz; no authoritative student-name record was found in the research Markdown files. The GitHub account spelling is not treated as a legal name.

This table describes the state **before remediation**. Final evidence is recorded separately in REQUIREMENTS_CHECKLIST.md.

| Component | Status | Evidence | Missing work |
|---|---|---|---|
| Semantic | PARTIAL | `scripts/hcr/adapter.py:PgVectorStore.semantic`; original chunk embeddings; MAX cosine per memory before LIMIT | Fresh execution and HTTP integration |
| Classification | PARTIAL | `classification.py`; exactly 3 descriptions on both sides; `PgVectorStore.classification` evaluates all 9 pairs | Fresh execution and HTTP integration |
| Hybrid | PARTIAL | `ranking.py:rrf`; equal weights, k=60, top10 candidates, top5 results, memory_id tie-break | HTTP integration and parity verification |
| Backend API | MISSING | Historical CLI explicitly states it is not connected to production API; `MemoryController` exposes a different production semantic mixture | Add minimal API in existing memory-service |
| PostgreSQL/pgvector | PARTIAL | Research schema and SQL exist; local pgvector:pg16 image and Docker available | Isolated real-DB tests for new API |
| API documentation | MISSING | Research Markdown/CLI guides exist, no diploma OpenAPI | Validated specification, English getting started/tutorial |
| Unit tests | PARTIAL | HCR Python tests; existing memory-service tests | Add API integration and regression coverage |
| Integration tests | PARTIAL | Python adapter DB tests are opt-in; memory-service has Testcontainers tests | Execute them; test all three API modes, ownership and failures |
| Code coverage | PARTIAL | Root Maven binds JaCoCo 0.8.12; no diploma threshold | Define scope, measure Java and Python, enforce 70% |
| CI pipeline | PARTIAL | 8 GitHub workflows; reactor unit suite excludes integration tags | Stage3 job with DB tests, specification validation and artifacts |
| README | PARTIAL | `scripts/hcr/README.md`, research overview, demo guide, saved benchmark results | Submission entry point with reproducible commands |

Environment: Java 21.0.13.1, Maven 3.8.7, Spring Boot 3.3.13 (root POM), system Python 3.12.3; research venv versions are captured with the test evidence. Existing local Ollama exposes the pinned `qwen3-coder:30b-16k` digest. E5 protocol pins `intfloat/multilingual-e5-small`, revision `614241f622f53c4eeff9890bdc4f31cfecc418b3`, 384 dimensions, query/passage prefixes.

The baseline `mvn -B -ntp -pl apps/memory-service -am test` succeeded: memory-service 282 tests, 0 failures/errors/skips. Existing desktop/audit changes are unrelated user work and are not part of this patch. Work proceeds on `diploma/stage3-semantic-classification-hybrid`.

Algorithm authority: `scripts/hcr/{protocol.json,prompts.json,adapter.py,ranking.py}` and `docs/research/hcr/{architecture.md,methodology-review.md}`. The historical prepared/frozen/run evidence remains unchanged. No university email/PDF with additional authoritative Stage3 criteria was found in the inspected research documentation; the supplied requirements govern this submission.
