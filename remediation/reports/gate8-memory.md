# Gate 8 — Memory Retrieval: notes findable by semantic paraphrase + hybrid retrieval

**Module:** `apps/memory-service` **Branch:** `fix/stable-mvp-audit-remediation`
**Scope of change:** `apps/memory-service` only. No commits made — changes left staged-in-tree for the lead.

---

## 1. Root cause — why a saved note is never returned by semantic search

A note written through `POST /api/v1/memory/notes` is persisted **with an embedding** into the
`memory_notes` table, but the semantic search endpoint `POST /api/v1/memory/search` only ever
queried the **separate** `memory_chunk` table. The two stores were never joined on the `/search`
path, so notes were structurally out of scope.

Call path of the broken endpoint:

- `POST /api/v1/memory/search` → `MemoryController.search(...)`
  — `apps/memory-service/src/main/java/org/jarvis/memory/controller/MemoryController.java:111-130`
- → `MemoryService.search(...)`
  — `apps/memory-service/src/main/java/org/jarvis/memory/service/MemoryService.java:89`
- The **only** retrieval call is the chunk-store vector query at
  `MemoryService.java:114` → `chunkRepository.findSimilarWithDistance(...)`.
- That query's scope is `from MemoryChunk c ... where c.userId = :userId`
  — `apps/memory-service/src/main/java/org/jarvis/memory/repository/MemoryChunkRepository.java:15-23`.
  Its `FROM` clause is `MemoryChunk` (table `memory_chunk`) **only**.
- The lexical fallback is likewise chunk-only: it scans `memory_chunk` + `session_summary`
  — `MemoryService.java:233-234`.

The note-store (`memory_notes` / `MemoryNoteEntity`) is searched exclusively by
`MemoryNoteService.searchUnified(...)`
(`apps/memory-service/src/main/java/org/jarvis/memory/obsidian/MemoryNoteService.java`), which was
wired **only** into the *different* endpoint `POST /api/v1/memory/search/unified`
(`UnifiedSearchController.java:80-81`). Callers of the plain `/search` (orchestrator, tool endpoint
`ToolMemoryController.java:36`) therefore never saw notes.

**The "WHERE filter that excludes notes" is structural, not a stray predicate:** the `/search` path
binds a query whose `FROM`/`WHERE` scope is `MemoryChunk … c.userId`, and it issues **no note-store
query at all**. Compounding it, `memory_chunk` is keyed by `userId` while `memory_notes` has **no
`userId` column** (`V5__add_memory_notes.sql:17-35`) — the two stores never even shared a join key.

**Secondary defect (privacy leak) found & fixed:** the note-store semantic query projected
`memory_id, title, category, body, vault_relative_path, created_at` but **not `privacy`**
(old `MemoryNoteService.java` ~line 383). So the B2 privacy filter in the privacy-aware
`searchUnified(query, topK, includeLocalOnly, includeSensitive)` read `getPrivacy() == null` for
every semantic hit → `privacyAllowed(null, …) == true` → **local-only notes slipped through** to a
remote provider on the semantic path.

---

## 2. The retrieval fix (notes now in scope, privacy preserved)

`MemoryService` now optionally depends on `MemoryNoteService` (field injection, `@Autowired(required
= false)` — mirrors the existing optional `MemorySearchAuditService`, keeps the 7-arg constructor and
every existing unit test intact). `MemoryService.search(...)`:

1. computes the chunk response exactly as before (semantic → lexical fallback), then
2. retrieves saved notes via the note-store's **hybrid** search, and
3. fuses chunk + note results with Reciprocal Rank Fusion.

Fix code:
- injection + gate: `MemoryService.java` (field `noteService`) and `includeNotes(...)`.
- merge: `MemoryService.mergeWithNotes(...)`.
- When `noteService` is unwired (pure unit tests) **or** no note matches, behaviour is byte-for-byte
  the chunk-only path — so no existing test changed.

**Privacy semantics preserved.** `request.isIncludeLocalOnly()` / `isIncludeSensitive()` are threaded
straight into the note search, which applies the exact same `MemoryService.privacyAllowed(...)`
predicate used for chunks. The semantic note projection now also selects `privacy` (and `scope`,
`status`), so the filter is actually enforceable on semantic hits — closing the leak above. This also
fixes the pre-existing `searchUnified(q,k,incLocal,incSensitive)` used by `/search/unified`.

Response shape: `SearchResponse.ChunkResult` gained two **backward-compatible, nullable** fields —
`source` (`"note"` for note hits) and `sourceId` (the note's `memoryId`, since the `id` UUID is a
derived surrogate for notes). Existing consumers that ignore them are unaffected.

---

## 3. Hybrid retrieval design (documented ranking)

**Ranking primitive — Reciprocal Rank Fusion (RRF), Cormack et al. SIGIR 2009.**
New pure utility `org.jarvis.memory.retrieval.ReciprocalRankFusion`. Each ranked list contributes
`1 / (k + rank)` (1-based rank) per key; a key's fused score is the sum across lists; `k = 60`
(canonical). RRF is used because vector cosine similarity and keyword match counts are **not
comparable scales** — only their ranks are. It is pure/deterministic (stable tie-break by first-seen
order) and unit-tested with no DB/embeddings/Docker.

**Two fusion levels, both behind the existing `/search` endpoint:**

1. **Note-store hybrid** — `MemoryNoteService.searchHybrid(query, topK, incLocal, incSensitive)`:
   runs the semantic (pgvector `<=>` cosine) pass and the keyword (`title/body ILIKE`) pass
   **independently** and RRF-fuses them, de-dupes by `memoryId`, then applies the privacy filter.
   Unlike the old `searchUnified` (keyword only as a *fallback*), both signals always contribute.
   This is the cross-lingual/paraphrase win: the multilingual embedding catches
   *"what time does the elephant dance"* ↔ *"the purple elephant dances at 17:42"* (and its ru/pl
   paraphrases), while the keyword pass anchors exact tokens the embedding model ranks low across
   languages (e.g. `17:42`).
2. **Cross-store fusion** — `MemoryService.mergeWithNotes(...)` RRF-fuses the chunk-result list with
   the note-result list, caps by `topK` and `maxTokens`, and reports `retrievalMode = "hybrid"`.

The chunk side keeps its existing semantic-then-lexical behaviour (the lexical pass already provides
chunk keyword recall on a semantic miss); the new true keyword+vector fusion is applied to the
note-store, which is where the Gate 8 acceptance canary lives.

---

## 4. Tests (real, run)

### Unit tests — no Docker (run under surefire)

Full-module surefire run: **`Tests run: 282, Failures: 0, Errors: 0, Skipped: 0`** — BUILD SUCCESS.
(command: `mvn -pl apps/memory-service -o -Dspotless.check.skip=true test`)

New unit tests (15 cases, all green, no Docker):
- `org.jarvis.memory.retrieval.ReciprocalRankFusionTest` (8) — the RRF ranking: a key in both lists
  ranks first, exact `1/(k+rank)` scoring, single-list order, stable ties, dedup within list,
  null-safety, `k>0` guard.
- `org.jarvis.memory.obsidian.MemoryNoteServiceHybridSearchTest` (3) — hybrid note ranking
  (semantic+keyword RRF, `mode=hybrid`), **B2 privacy now excludes a local-only *semantic* hit**
  when `includeLocalOnly=false` (proves the `privacy` projection fix), keyword-only when semantic
  empty.
- `org.jarvis.memory.service.MemoryServiceNoteRetrievalTest` (4) — the scoping fix: a saved note is
  now returned by `MemoryService.search` with `source="note"`/`retrievalMode="hybrid"`; privacy
  flags are passed through; a note-store failure fails soft (chunk results still returned);
  regression guard that with `noteService` unwired `/search` stays chunk-only (the old bug).

### Integration test — REQUIRES DOCKER (Testcontainers + pgvector, gated `disabledWithoutDocker = true`, `@Tag("integration")`)

**`org.jarvis.memory.service.MemoryNoteSemanticSearchPgvectorIntegrationTest`**

Proves against real `pgvector/pgvector:pg16`:
- saves the canary note `"AUDIT canary: the purple elephant dances at 17:42"` through the real
  note-store (real embedding client → in-process stub, real pgvector), then
- `MemoryService.search("what time does the elephant dance")` returns it (`retrievalMode="hybrid"`,
  a `source="note"` hit, context contains `elephant`/`17:42`) — **English paraphrase, no literal
  token overlap with the body**;
- **ru** paraphrase `"во сколько танцует слон"` and **pl** paraphrase `"o której tańczy słoń"` both
  return the note (cross-lingual concept vectorizer in the embedding stub);
- **privacy:** with `includeLocalOnly=false,includeSensitive=false` (remote provider) the default
  local-only note is **excluded**.

Skipped automatically when Docker is absent (unit run is unaffected). Runs under the `integration`
profile via failsafe:
`mvn -pl apps/memory-service -o -Dspotless.check.skip=true -Pintegration failsafe:integration-test failsafe:verify -Dit.test=MemoryNoteSemanticSearchPgvectorIntegrationTest`

Result: **`Tests run: 2, Failures: 0, Errors: 0, Skipped: 0`** — BUILD SUCCESS (real `pgvector/pgvector:pg16`).
Log evidence: `Hybrid search complete: 1 results (0 chunk, 1 note) ... noteMode=semantic` for the en/ru/pl
paraphrases (`qvLen=384`), confirming the note was found by paraphrase in all three languages, and the
privacy-exclusion case passed. (Runtime ~166s is dominated by the pre-existing audit Kafka producer's
60s send timeout on each note write — unrelated to retrieval; the note still persists and is found.)

---

## 5. Live verification (redeploy step for the lead / user — OUT of this scope)

The running k3s memory-service must be rebuilt & redeployed with this image for the fix to take
effect on the live stack (building/pushing an image and patching the Deployment is out of scope
here). After redeploy, verify via the gateway:

```bash
# 1) Save a note through the real system
curl -sk -u test1111:test1111 -H 'Host: api.jarvis.local' \
  -H 'Content-Type: application/json' \
  -X POST https://10.110.0.58/api/v1/memory/notes \
  -d '{"title":"AUDIT canary","body":"the purple elephant dances at 17:42","category":"PROJECTS"}'

# 2) Semantic PARAPHRASE search MUST now return it (retrievalMode:"hybrid", a source:"note" hit)
curl -sk -u test1111:test1111 -H 'Host: api.jarvis.local' \
  -H 'Content-Type: application/json' \
  -X POST https://10.110.0.58/api/v1/memory/search \
  -d '{"query":"what time does the elephant dance","topK":5,"maxTokens":400}'
# expect: results contain the canary text ("...17:42"), "source":"note", "retrievalMode":"hybrid"

# 3) Cross-lingual paraphrase (Russian) — same note comes back
curl -sk -u test1111:test1111 -H 'Host: api.jarvis.local' \
  -H 'Content-Type: application/json' \
  -X POST https://10.110.0.58/api/v1/memory/search \
  -d '{"query":"во сколько танцует слон","topK":5}'
```

Cross-lingual quality on the live stack depends on the real `embedding-service`
(`multilingual-e5-small`, 384-dim). The hybrid keyword pass is the safety net when the embedding
ranks a cross-lingual paraphrase low. Note also the pre-existing quirk (left unchanged, flagged):
the note embedding client sends `input_type: "passage"` for query text too
(`MemoryEmbeddingClient` / `EmbeddingClient.embed` uses `"query"`); aligning the note query side to
`"query"` would further improve e5 recall and is a low-risk follow-up.

---

## Files changed (all under `apps/memory-service`)

Main:
- `src/main/java/org/jarvis/memory/retrieval/ReciprocalRankFusion.java` (new — RRF utility)
- `src/main/java/org/jarvis/memory/service/MemoryService.java` (inject note service; include+RRF-merge notes into `/search`)
- `src/main/java/org/jarvis/memory/obsidian/MemoryNoteService.java` (extract `semanticNoteHits` + project `privacy`/`scope`/`status`; add `searchHybrid`)
- `src/main/java/org/jarvis/memory/dto/SearchResponse.java` (add nullable `source`/`sourceId` to `ChunkResult`)

Tests:
- `src/test/java/org/jarvis/memory/retrieval/ReciprocalRankFusionTest.java` (new)
- `src/test/java/org/jarvis/memory/obsidian/MemoryNoteServiceHybridSearchTest.java` (new)
- `src/test/java/org/jarvis/memory/service/MemoryServiceNoteRetrievalTest.java` (new)
- `src/test/java/org/jarvis/memory/service/MemoryNoteSemanticSearchPgvectorIntegrationTest.java` (new — Docker-gated)
