# HCR study v3 audit and decisions

Title: **Development and Experimental Evaluation of a Retrieval Method for AI Assistant Long Term Memory Based on Hypothetical Semantic Classifications.** Author: Denis Hajdukiewicz. Supervisor: Natalia Fishchukova.

Base commit: `80198d2e1071fafe503bde633e6ca91112c6d455`. Initial working tree and source-document hashes: [initial-audit.json](evidence/initial-audit.json). Existing unrelated desktop/audit changes are preserved. Work is isolated on `diploma/hcr-main-study-v3`.

Sources inspected: `Diplom_BA_Hajdukiewicz_Denis.docx` (available filename variant of the requested BA), sections 2.1–2.9 and Appendix A; `Jarvis_HCR_Defense.pptx`, all nine slides and speaker notes. `Jarvis_Submission_and_Defense_Prep.docx` was not found in the repository or available Downloads/Documents. Original documents were not edited.

| Component | Existing evidence | Required v3 action |
|---|---|---|
| Semantic | `scripts/hcr/adapter.py`, exact PostgreSQL cosine MAX over all chunks before limit | Reuse unchanged; candidate depth 20 |
| Classification | Same adapter, cross product of three query/stored vectors; `classification.py` validates JSON | Add eight-word validation, bounded retries, state and provenance |
| Hybrid/Fusion | `scripts/hcr/ranking.py`, equal RRF, constant 60 | Reuse with 20 unique source candidates per branch |
| Model integration | Existing Java bridge invokes production ChunkingService and LlmClient; production Python Embedder loads pinned E5 | Reuse actual local services/weights; no replacement vectors in live study |
| DB identity | Dedicated `hcr_*` schemas; conversation_message → hcr_memory; chunks/source arrays; classification FK | Add direct nonnullable chunk FK, namespace capability, scenario/state/cache/snapshot tables and cascade lifecycle |
| Stage 3 API | Existing four Java endpoints implement historical protocol v2 | Preserve that contract and all historic evidence; v3 research is invoked through the extended existing CLI |
| Dataset/metrics | Historical 30-record/15-query experiment | Keep immutable; new independent 30/20 pilot and 300/100 main study |
| Evaluation | Query metrics and frozen replay existed | Add scenario-level randomization/bootstrap, complete exports and fresh latency |
| Deletion/isolation | Stage 3 owner filters; no research deletion/cache lifecycle | Add namespace capabilities, transactional cascade, cache invalidation, invalidated snapshots and receipts |

The legacy production conversation-memory migration V2 defines IVFFlat cosine with `lists=100`; memory notes and screen context have separate indexes. The historical controlled HCR baseline already used **exact scans**, as does v3. Thus there is no change from ANN to exact within this comparison and no ANN result is presented as an exact control. The whole production mixed lexical/notes retrieval path is outside this experiment.

Conflicts resolved before main scoring:

1. Historic protocol v2 has depth 10 and 15 questions. BA/slides require depth 20 and 100 main questions. v3 preserves historical files and introduces the specified new profile.
2. Historic classification validation has no eight-word cap. v3 enforces exactly three different labels and 1–8 whitespace-separated tokens (punctuation/hyphenation within a token counts once); comparison uses normalized whitespace and casefold for distinctness.
3. Slides say Fusion; API/code say Hybrid. CLI `fusion` is an alias of `hybrid`, not an additional algorithm.
4. The first v3 draft accidentally prefixed content twice because JarvisBridge already adds `user:`. This new-adapter defect was corrected before the final pilot/main freeze; all final representations were regenerated with one prefix. It is not evidence of a classification benefit.
5. Pilot prompts v3.1/v3.2 produced overlong labels. Failed artifacts are retained under `runs/pilot-draft-*`. v3.3 uses concise labels with at most three actual generation attempts. No truncation, fabricated labels, or Semantic fallback is used. Response grammar alone did not enforce length reliably on this local provider, so application validation remains mandatory.
6. Human review of source relevance and generated-label faithfulness is pending. Automated quote/quota checks do not replace it; results must remain preliminary until review. No participant study is claimed.

7. A concurrent Maven `clean` during preparation removed the first draft's ignored `target/` credentials and Java-bridge build files. Indexing was interrupted before any main scoring. Database rows were preserved; namespace capabilities were rotated using the local DB owner, the bridge was rebuilt, and ready representations were reused after hash validation. Private runtime settings now live outside build outputs in `.hcr-study-private/`. This is a setup correction, not an algorithm/data/prompt change. The earlier completed pilot manifest/run is retained, and a new preparation manifest records the infrastructure revision.

8. Review of the measurement path found an internal per-text LRU in the production E5 embedder. The first partial timing run disabled only query/result caches and is therefore excluded from NFR01. A separate `fresh_latency.py` measurement adapter clears that LRU before every actual encoding batch, with its own source hash and regression test. The complete 900-request timing measurement is restarted. Frozen quality data, labels, prompts, model configuration and ranking code are unchanged; this corrects a measurement defect after quality evaluation, not a quality-tuning change.

Security boundary: this is a trusted local researcher CLI. A capability is checked for each active namespace before search/evidence/delete/cache operations; each namespace has separate SQL tables. DB-owner credentials necessarily allow administrative access and are not an end-user security boundary. This does not claim PostgreSQL RLS or a public multi-tenant deployment.

Sources for implementation: [pgvector exact search/cosine](https://github.com/pgvector/pgvector), [PostgreSQL 16 constraints](https://www.postgresql.org/docs/16/ddl-constraints.html), [original RRF paper](https://cormack.uwaterloo.ca/cormack/cormacksigir09-rrf.pdf), [Smucker et al. randomization/bootstrap analysis](https://ciir-publications.cs.umass.edu/getpdf.php?id=744), [E5 model card](https://huggingface.co/intfloat/multilingual-e5-small). Numerical choices come from the supplied BA, not post-result optimization.
