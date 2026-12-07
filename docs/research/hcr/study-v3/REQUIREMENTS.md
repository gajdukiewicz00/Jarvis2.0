# Requirement → implementation → check → evidence

PASS means an executed check exists within the stated experimental scope. PARTIAL means the stated review is still missing. NOT ACHIEVED denotes an observed failed target, not a missing implementation. No whole-Jarvis readiness claim is made.

| BA / slide / requirement | Implementation | Test or command | Actual evidence | Status |
|---|---|---|---|---|
| Sources, BA 2.1–2.9 / Appendix A, slides + notes | Audit and source hashes | DOCX/PPTX XML extraction, source inspection | `evidence/initial-audit.json`, `AUDIT.md`; defense-prep DOCX unavailable | PARTIAL source availability |
| US01 controlled import | `study/store.py::import_records`, isolated schema | CLI `import`; duplicate/idempotence/atomicity tests | 300 main + 30 independent pilot records; `data/`, manifests | PASS |
| US02 three descriptions, embeddings, provenance/state | `study/core.py`, existing JarvisAdapter, `study_record` | Live `index`/`prepare`; parser/retry tests | 330 memories + 120 queries; three distinct labels ≤8 words each; `evidence/algorithm-audit.json` | PASS structural implementation; PARTIAL human faithfulness review |
| US03 Semantic | Existing `adapter.py::semantic`, MAX before limit | Numerical/real-pgvector tests and 100 main queries | Original sources resolved, exact cosine; 100 recorded rows | PASS |
| US04 Classification | Existing `adapter.py::classification`, full 3×3 product | Third-to-third matching and real-pgvector tests | 100 recorded main rows with matched descriptions | PASS |
| US05 Hybrid/Fusion | Existing `ranking.py::rrf`, depth 20 / constant 60 | Hand-calculated examples, >20 chunks, missing branch, ties | 100 real main rows, unique source candidates and top five | PASS |
| US06 independent corpus and gold | `study/dataset.py`, quote/quota validation | Dataset tests and manual-review sheets | 300/100/50 main; 30/20/5 pilot; exact category quotas; 15 multi-source questions | PARTIAL: independent human label review pending |
| US07 metrics and primary statistics | `study/statistics.py`, evaluator | Known-null/positive tests; main evaluation | 300 main rows; 50 scenario means; 100000 flips; 10000 bootstrap resamples | PASS execution |
| US08 reproducible export/source evidence | CLI, frozen manifests, `replay.py` | Freeze/preflight tampering tests, empty-DB restoration | JSON/CSV + original sources/provenance; `evidence/empty-db-replay.json` | PASS |
| US09 namespace deletion | FK cascades, cache revision, snapshot invalidation | Real-DB lifecycle and injected SQL-trigger failure | `evidence/runtime-checks.json`; receipt, zero active derivatives, no false success on failure | PASS within active CLI/DB scope |
| US10 minimal research interface | Existing research CLI extended | Import → query → JSON export; all modes/evidence commands | `evidence/walkthrough.json`, `evidence/demo-*.json`, README | PASS (CLI) |
| US11 lexical comparison | Deferred Could story | Not part of three-mode comparison | Scope in audit | OUT OF SCOPE |
| US12 temporal reasoning | Explicit future work | No implementation claimed | Audit/report | FUTURE WORK |
| Practical quality goal: Hybrid Recall +0.10 | Fixed primary comparison | Scenario-level inference | −0.220; 95% interval [−0.30004, −0.14333] | NOT ACHIEVED |
| Multi-memory goal ≥10/15 complete | Gold set completeness | Main evaluator | Hybrid 2/15, Semantic 2/15, Classification 3/15 | NOT ACHIEVED |
| NFR01 fresh p95 ≤15 s; timeout 30 s | `fresh_latency.py`, `engine.py`, POSIX deadline | 100 questions × three repeats × three modes; deadline regression | 900/900 success; p95 0.03232 / 0.85837 / 0.79471 s; full JSON/CSV in final latency directory | PASS on declared local environment |
| NFR02 unique, resolvable top five | Source aggregation, original-source joins | All pilot/main results checked | 360/360 quality rows have five unique, resolvable original sources | PASS |
| NFR03 ≥20 negative namespace checks | Capability authorization and isolated schemas, including caches | Twenty actual cross-namespace operations + integration tests | `evidence/runtime-checks.json`: 20 denied, zero leaks | PASS for trusted CLI boundary, not DB-admin isolation |
| NFR04 three cached reruns | Frozen representations/configuration and source checks | CLI `rerun` | 3 ×300 rows; exactly equal IDs/ranks/scores/metrics, difference 0 | PASS |
| NFR05 active derivative deletion ≤5 s | Transactional cascades and cache/snapshot handling | Delete then inspect DB/cache/all modes | 1.10 ms deletion transaction; zero remaining active rows | PASS; exports/backups separately retained |
| NFR06 ≥99/100 checks over two hours | `health_session.py` | 100 real scheduled dependency probes over 7200 seconds | 100/100 success, elapsed 7200.064 s | PASS for declared DB/Ollama availability probes |
| NFR07 walkthrough ≤5 min after setup | CLI/`verify_runtime.py` | Agent-timed three-source live import/index/query/export | 6.71 s; `evidence/walkthrough.json` | PASS scoped walkthrough; not a human study |
| NFR08 web keyboard/contrast | CLI-only study interface | No new study web UI | README and scope | NOT APPLICABLE |
| NFR09 secrets | Private mode-0600 ignored settings, environment injection | Actual runtime-value and credential-pattern scan | `evidence/secret-scan.json`; no findings in new study artifacts | PASS scoped scan; no blanket claim about unrelated legacy files |
| NFR10 visible timeout/provider/data/index failures | Error status/type/mode/elapsed, no fallback | Provider doubles, real-DB missing table/trigger failures, validation tests | JUnit tests; retained failed pilot attempts; successful quality requests are distinct from empty/error cases | PASS |
| Tests/build/regressions | Existing Maven stack plus new study tests | Scoped Maven verify; 136 Python cases | `VERIFICATION.md`: 768 listed non-overlapping passes, no failures/skips | PASS scoped; desktop not reclassified |
| Coverage ≥70% | pytest-cov / existing JaCoCo | Enforced gates | New study 74.38%; all HCR Python 79.81%; historical Java HCR scope 98.65% | PASS stated scopes |
| CI | Existing Stage 3 plus `hcr-study.yml` | Actual GitHub Actions | Code CI metadata and final artifact-run metadata under `evidence/` | PASS: 964b2b2 study/Stage3 CI, including 300-row exact replay; evidence/ci-final.json |

Open items: independent human relevance/faithfulness review; the unavailable defense-preparation DOCX; external validity beyond this synthetic template-based dataset. Negative quality goals must remain visible in the defense. Existing data/model/ranking parameters must not be tuned against these main results; any follow-up is a new, separately versioned experiment.
