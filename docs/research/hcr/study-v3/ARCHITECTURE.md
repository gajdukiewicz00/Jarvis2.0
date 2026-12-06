# Data and retrieval architecture

The v3 CLI calls `StudyStore(PgVectorStore)` and `Representations(JarvisAdapter)`. The existing adapter supplies exact PostgreSQL SQL, production Java chunking/LLM calls through `JarvisBridge`, and the existing Python E5 Embedder. `SearchEngine` adds namespace checks, a 30-second query deadline, cache handling and explicit failures. Evaluation/statistics are separate modules; only they can read labels.

```mermaid
erDiagram
  conversation_message ||--|| hcr_memory : source
  hcr_memory ||--|| study_record : scenario_state_provenance
  hcr_memory ||--|{ memory_chunk : content_embeddings
  hcr_memory ||--|{ hcr_classification : three_descriptions
```

Each namespace owns its own `hcr_study_<name>` schema. `hcr_study_registry.namespace` holds only a name and a SHA-256 capability digest. All public operations authorize the requested namespace before using its schema, including evidence, deletion and cache reads/writes. The local operator holds DB-owner credentials and can administratively bypass this boundary; no RLS claim is made.

The original research schema is `scripts/hcr/schema.sql`; the additive migration is `scripts/hcr/study/schema.sql`. It is applied only within the new study schema, never to historical schemas or `public` source data. Source identity is a deterministic UUID derived from namespace and `memory_id`. The primary key for a memory is unique within its namespace; identical text in different records does not merge them. Each chunk has a nonnullable source-memory FK, each description has a source FK and ordinal 0–2, and all embeddings are `vector(384)`. Source deletion cascades through those links. `study_record` stores scenario, source/config hashes, pending/ready/error state, model provenance and original representation artifacts.

Content chunks use the existing 500-character / 50-overlap / 100-minimum Java chunker with its short-text fallback. `JarvisBridge` adds `user:` exactly once. E5 receives query/passsage prefixes through the existing embedder and returns normalized vectors. The exact model revision, generation digest and parameters are in the protocol and manifest. No chunk/classification cap is applied before source aggregation.

SQL implementation is inherited from `PgVectorStore.semantic` and `.classification` in `scripts/hcr/adapter.py`. Semantic is `MAX(1 - cosine_distance)` over all source chunks. Classification is the maximum over the full 3×3 query/stored description cross product. Both apply the inherited 0.5 similarity threshold, then order by score descending and source ID ascending using C collation. Each contributes up to **20 unique memories**. Hybrid reuses `scripts/hcr/ranking.py::rrf` with equal weights, ranks starting at one and constant 60; missing entries contribute zero. Final output is up to five unique original sources. No ANN index exists in the experimental schema; B-tree indexes support source FKs.

`study_cache` holds query/result artifacts keyed by query, mode and configuration, with a namespace-local revision. Imports/updates/index replacement/deletion clear affected caches, advance the revision and invalidate `study_snapshot` registrations. Snapshots store a hash and validity flag; frozen disk exports are immutable. Retrieval checks completeness before returning either cached or computed results. A repeatable-read transaction covers both ranking branches and source resolution.

Generation failures get bounded retries (maximum three calls). Validation checks strict JSON, exactly three strings, nonblank/distinct labels and eight-word maximum. It does not mechanically prove absence of semantic hallucinations. Memory failures remain unindexed and block comparison. Frozen query-generation errors remain explicit and score zero for Classification/Hybrid; Semantic can use its own successful embedding. A failed branch never silently becomes another mode.

Metrics: Hit@5 is any relevant source in the first five; Recall@5 is retrieved gold count divided by gold-set size; MRR@5 is reciprocal rank of the first relevant source, otherwise zero. All 100 queries remain in each macro denominator, including failed attempts. Primary inference averages the two paired Hybrid–Semantic recall differences within each of 50 scenarios. The Monte Carlo two-sided p-value is `(extreme + 1)/(100000 + 1)`. The percentile interval uses 10000 resamples of whole scenarios; seeds are fixed in the protocol. Repeated timing/replay runs are not additional independent scenarios.
