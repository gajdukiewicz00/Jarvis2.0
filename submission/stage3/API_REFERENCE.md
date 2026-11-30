# Diploma API reference

Machine-readable contract: [openapi.json](openapi.json). Four HTTP operations support only Semantic, Classification, Hybrid and their necessary source records.

Base URL for the reproducible local demonstration: `http://127.0.0.1:18093`.

All requests require the existing Jarvis internal `X-Service-Token` JWT. `X-User-Id` delegates the owner only when a valid internal token carries `SVC_INTERNAL`; otherwise the authenticated token subject is used. Internal tokens are for trusted services/local experiments, never untrusted end users. The existing API gateway can forward `/api/v1/memory/**`, but its independent user login and proxy timeouts are not part of this submission's direct-service contract.

| Method/path | Request | Successful response |
|---|---|---|
| `POST /api/v1/memory/hcr/memories` | `{"memory_id":"m1","text":"A source fact"}` | 201: `{"memory_id":"m1","text":"A source fact","version":1}` |
| `GET /api/v1/memory/hcr/memories/{id}` | Path ID | 200: original text, ID and current version |
| `PUT /api/v1/memory/hcr/memories/{id}` | `{"text":"Updated fact","version":1}` | 200: updated text and incremented version |
| `POST /api/v1/memory/hcr/search` | `{"query":"A question","mode":"semantic","top_k":5}` | 200: mode, top_k, ordered results |

Memory IDs are ASCII letters/digits/underscore/hyphen, length 1–64, unique per owner. Text/query must be nonblank, up to 4000 Java characters. `top_k` defaults to 5 when absent/null and accepts integers 1–5. `mode` is mandatory: `semantic`, `classification`, or `hybrid`. Unknown JSON properties are ignored by the existing Spring mapper; they never change the authenticated owner.

Each search hit has `memory_id`, original `text`, contiguous 1-based `rank`, and numeric `score`. Results contain unique IDs; no match is `200` with an empty array.

## Algorithms and persistence

The API follows [protocol v2](../../scripts/hcr/protocol.json) and uses the exact [existing prompts](../../scripts/hcr/prompts.json), copied into the JAR by Maven. It reuses Java `ChunkingService` with the `user: ` prefix and short-fact fallback, and `EmbeddingClient` with E5 `query`/`passage` modes.

- **Semantic:** embed the original query; exact cosine against original memory chunks; take maximum score per `memory_id` before selecting up to 10 candidates.
- **Classification:** generate exactly three distinct, nonblank semantic descriptions for the query; compare their query embeddings against each memory's three saved classification passage embeddings; take the maximum of **all nine pairs** per `memory_id` before selecting up to 10 candidates.
- **Hybrid:** obtain both candidate lists; add `1/(60 + rank)` for each occurrence in each list. Both weights are 1; raw cosine scores are not added or normalized. Then select up to `top_k` unique IDs.

Both cosine branches use threshold `>= 0.5`. Equal scores use ascending ASCII memory IDs (`COLLATE "C"` in PostgreSQL). There is no ANN preselection, lexical fallback, recency weighting or pinning. A failure in either Hybrid component fails the request rather than returning a partial result.

Flyway V11 adds `hcr_memory_record` (owner, ID, original text, version) and `hcr_memory_representation` (owner+ID foreign key, kind, ordinal, text, `vector(384)`). Creation commits original chunks and all three classifications atomically. An update generates the replacement first, then replaces all representations in one transaction guarded by the expected version. Failed generation or a failed database write preserves the prior committed record. Search uses a repeatable-read transaction so both branches and original returned text share a consistent snapshot.

These tables are separate from the historical Python experiment schemas and the platform's legacy conversation/note storage. There is no hidden migration of private platform memories.

## Errors

Controller errors use `{"code":"...","message":"..."}` with safe messages; SQL and raw model responses are not returned.

| HTTP | Code / behavior |
|---|---|
| 400 | `INVALID_REQUEST` — malformed JSON, blank input, invalid mode/range/type, missing version |
| 401/403 | Authentication rejected; inherited filter responses can have a framework body or no body |
| 404 | `MEMORY_NOT_FOUND` — also used for another owner's record |
| 409 | `MEMORY_EXISTS` for duplicate creation; `VERSION_CONFLICT` for stale updates |
| 502 | `INVALID_MODEL_OUTPUT` — malformed JSON, wrong classification count, duplicates, unexpected model, invalid vector |
| 503 | `DEPENDENCY_UNAVAILABLE` — model, embedding or database failure |

Method/media-type errors follow Spring's standard responses. All relevant schemas, examples and status codes are in the OpenAPI document. See [recorded live responses](TEST_RESULTS/live-api-smoke-final.json) for fresh real-model evidence; deterministic examples in the specification are labelled as such.
