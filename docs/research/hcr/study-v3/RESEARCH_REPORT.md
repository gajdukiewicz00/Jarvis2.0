# Experimental research report

**Development and Experimental Evaluation of a Retrieval Method for AI Assistant Long Term Memory Based on Hypothetical Semantic Classifications.**  
Author: Denis Hajdukiewicz. Supervisor: Natalia Fishchukova.  
Study: v3, executed 6 December 2026. **Preliminary pending independent human review of synthetic labels and description faithfulness.**

## Finding

The proposed practical improvement was **not achieved**. Under the frozen labels, Hybrid has lower Recall@5 than Semantic on this synthetic collection. The implementation and real end-to-end experiment are completed independently of whether the hypothesis succeeds. The results do not establish effectiveness on real personal histories.

| Mode | Hit@5 | Recall@5 | MRR@5 | Failed quality requests |
|---|---:|---:|---:|---:|
| Semantic | 0.900000 | 0.845000 | 0.847500 | 0/100 |
| Classification | 0.480000 | 0.410000 | 0.303000 | 0/100 |
| Hybrid | 0.720000 | 0.625000 | 0.582667 | 0/100 |

Primary effect, Hybrid minus Semantic Recall@5: **-0.220000** (absolute units). The 95% scenario-bootstrap percentile interval is **[-0.30004167, -0.14333333]**. The two-sided paired-randomization Monte Carlo p-value is **0.000009999900**; no sampled sign flip was at least as extreme, so the plus-one estimator gives 1/100001, not zero. The interval is wholly negative. This supports a disadvantage on this particular labelled collection, not an improvement. The practical target of **+0.10** is not met.

The 15 multi-memory questions require two or three sources. All sources were found by Semantic in **2/15**, Classification in **3/15**, and Hybrid in **2/15**. The Hybrid target of at least **10/15** is not met.

Evidence: [query-level JSON](runs/main/evaluate-5a53f517be1249288c9dfa8ad9e7dfe6/queries-1.json), [CSV](runs/main/evaluate-5a53f517be1249288c9dfa8ad9e7dfe6/queries-1.csv), [metrics and scenario differences](runs/main/evaluate-5a53f517be1249288c9dfa8ad9e7dfe6/summary.json), [run receipt](runs/main/evaluate-5a53f517be1249288c9dfa8ad9e7dfe6/run.json), [frozen manifest](runs/main/frozen-manifest.json).

## Design and methods

The main corpus has 300 invented memories in 50 scenarios, six notes and two questions each. Five domains contribute ten scenarios each. There are 20 direct, 20 paraphrase, 15 identifier, 15 distractor, 15 multi-memory and 15 changed-decision questions. All have a complete explicit gold set and source-based rationale. The separate pilot has 30 memories in five different scenarios and 20 questions. Data, question, scenario and identifier checks are in [data audit](evidence/data-audit.json); source/gold and description review sheets are under `data/`.

Pilot prompts were checked before the main scores. Overlong outputs in drafts v3.1/v3.2 were rejected, not truncated or fabricated; those artifacts are retained. The final v3.3 prompt produced valid representations for all 330 sources and 120 queries. [Preregistration](evidence/preregistration.json) predates main indexing. The main manifest freezes original data, questions/labels, descriptions/vectors, source code, models/configuration and hashes before the first quality calculation. A setup-only correction is separately recorded in [setup correction](evidence/setup-correction.json). No data, labels, prompts, model or ranking parameter was tuned after main scoring.

Semantic uses the maximum cosine similarity of the original query to all chunks of a source. Classification uses the maximum over all nine pairs of three query and three memory descriptions. Each branch aggregates by source ID before taking up to 20 unique candidates. Both retain the inherited 0.5 similarity threshold. Hybrid uses equal-weight RRF, sum of 1/(60+rank), with one-based ranks, missing-branch contribution zero, final top five and ascending memory-ID ties. The controlled baseline and new study both use exact pgvector scans. The unrelated production IVFFlat baseline (`lists=100`) was not substituted into this comparison.

All representations use the existing Jarvis components: Java ChunkingService/LlmClient via the existing research bridge, pinned multilingual E5 small (384 dimensions), local Qwen3-Coder 30B Q4_K_M and PostgreSQL 16.15 / pgvector 0.8.6. Exact model hashes, parameters, package versions, CPU/GPU, loopback network and concurrency are in the manifest and [model/environment evidence](evidence/model-and-image.json). Model generation receives only the single memory/question, never labels or answers. Main retrieval uses real embeddings and real SQL, not model doubles or query-ID lookup.

Metrics use original memory IDs. Recall is the fraction of the full gold set retrieved, not the fraction of queries with a hit. Errors retain zero quality in the 100-query denominator. The primary statistic first averages the two paired differences within each scenario, then uses 100000 two-sided sign flips over the 50 scenario means and 10000 bootstrap resamples of whole scenarios. Seeds are 613021 and 613022. Other modes/categories are descriptive; no multiplicity-adjusted confirmatory claims are made for them. Replays and latency repetitions are not independent additional scenarios.

## Descriptive category results

| Category | Questions | Semantic Recall@5 | Classification Recall@5 | Hybrid Recall@5 |
|---|---:|---:|---:|---:|
| direct | 20 | 1.000000 | 0.500000 | 0.700000 |
| paraphrase | 20 | 1.000000 | 0.400000 | 0.700000 |
| identifiers | 15 | 0.400000 | 0.333333 | 0.333333 |
| distractors | 15 | 1.000000 | 0.400000 | 0.800000 |
| multi_memory | 15 | 0.600000 | 0.466667 | 0.566667 |
| changed_decisions | 15 | 0.966667 | 0.333333 | 0.600000 |

The pilot had Recall@5 1.000000 / 0.758333 / 0.958333 for Semantic / Classification / Hybrid. Pilot observations were not pooled into main inference.

Thirty main questions have lower Hybrid recall than Semantic. [Inspect their actual descriptions/rankings](evidence/error-analysis-examples.json). For example, `main-s01-q2` asks about Aster's internal demo. Semantic retrieves `main-s01-m3` first; Hybrid's five results belong to other scenarios. The matched descriptions repeatedly say “internal training demo”, losing the scenario distinction. In `main-s02-q1`, several unrelated sources share “signed launch checklist storage”. These examples are consistent with generic-description collisions; they are observations, not a separately tested causal attribution.

## Reproducibility and lifecycle

Three cached reruns produce exactly identical IDs, ranks, scores and metrics. The evaluator resolves every returned source in PostgreSQL; no duplicate or unresolvable top-five sources were found in pilot/main. Frozen real-model artifacts were also [restored into a new empty isolated database](evidence/empty-db-replay.json) with matching source/representation/DB hashes. Restoration is a replay, not an independent experiment.

[Runtime checks](evidence/runtime-checks.json) show twenty denied cross-namespace operations, including search, evidence, deletion and caches; no leaks. Deletion removed all six checked active source/derivative/cache tables and invalidated the registered snapshot. The receipt contains ID/status, not removed text; the measured deletion transaction took approximately 1.10 ms. Separate real-DB failure tests establish rollback and visible incomplete-deletion blocking. Export/backup retention is explicitly separate.

The [agent walkthrough](evidence/walkthrough.json) imported/indexed three synthetic sources, executed a real-model Hybrid query and exported JSON in 6.71 seconds after setup. It is not a human usability study and does not claim that regenerating the entire 300-record index takes that time.

The [two-hour observation](evidence/health-two-hours.jsonl) recorded 100/100 successful local PostgreSQL/pgvector SQL and pinned-Ollama availability checks over 7200.064 seconds. This is the declared research-dependency health check, not a production availability SLA or continuous response-quality test.

## Timing, tests and remaining limits

The complete fresh-query timing results and test/coverage evidence are reported in [VERIFICATION.md](VERIFICATION.md). An initial partial timing attempt retained E5's per-text LRU despite bypassing query/result caches; it is marked `INVALID_FOR_NFR01.json` and excluded. The corrected measurement uses `fresh_latency.py`, whose adapter clears the LRU before every actual encoding batch. It has a separate measurement source hash and regression test. Frozen quality representations and rankings were not modified by this measurement correction.

Human annotation review remains pending. In particular, code can validate description structure and word counts but cannot prove semantic faithfulness. Templates, repeated phrasing, English-only synthetic questions and a single local model/hardware configuration limit generalization. Scenario grouping addresses the paired within-scenario design, not all possible dependencies between template families. There is no real-user study, temporal reasoning engine, generated-answer evaluation or production multi-tenant security claim. The active CLI is a trusted researcher interface; DB administrators can bypass application namespace capabilities.

AI assistance created the new code, synthetic templates, tests, exports and report. The agent performed automated source-quote/structural checks and inspected observed failure examples. No student/supervisor annotation approval is invented. See [retention and review policy](RETENTION_AND_REVIEW.md), [licenses and primary sources](LICENSES_AND_SOURCES.md), and [precise defense corrections](DEFENSE_CORRECTIONS.md).
