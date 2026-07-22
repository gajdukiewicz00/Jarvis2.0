# Final Independent Review — Jarvis 2.0 Stabilization Sprint

**Branch:** `fix/stable-mvp-audit-remediation`
**Commit range reviewed:** `32c4495..c9684dd` (HEAD)
**Reviewer stance:** adversarial / evidence-first — every gate verdict is tied to a log line or a source line; unsupported claims are rejected.
**Date:** 2026-07-22

---

## Verdict summary

| Gate | Verdict | Primary evidence |
|------|---------|------------------|
| 3 — full reactor 3× BUILD SUCCESS, all 24 modules | **SUPPORTED** | `reactor-3x-summary.log`: RUN1/2/3 `EXIT=0 … BUILD SUCCESS`; `reactor-3x-run3.log:23774-23801` Reactor Summary = 24 modules, every one `SUCCESS`; grand total `Tests run: 1384, Failures: 0, Errors: 0, Skipped: 7` (desktop), the 7 skips are env-conditional, not hidden ITs |
| 2 — real Postgres container ITs EXECUTE (not skip) | **SUPPORTED** | `pverify-life-tracker.log:2245-2247` `Container postgres:16 started` (real JDBC `localhost:32784/jarvis_db_test`); `:2397` `LifeTrackerIntegrationTest Tests run: 11, Failures: 0, Errors: 0, Skipped: 0`; `:2406` BUILD SUCCESS. Default reactor Docker-free *by design* (pom: surefire excludes `integration,microk8s`; failsafe group `__no_containers__`), not hiding |
| 1 — P0 audio conversion real, live NOT overclaimed | **SUPPORTED** | `PcmAudioConverter.kt` real DSP; `AudioRecorder.kt:139,148` streams through it; `AudioCaptureConversionE2eTest` green in-reactor (`reactor-3x-run3.log:22835` `Tests run: 3`); asserts 16 kHz sample count + RMS signal preservation + silence-in→silence-out. Report explicitly scopes out live-mic |
| 7 — finance validation 400 not 500, dry-run repair | **SUPPORTED** | `FinanceValidation.parseMonth` throws `IllegalArgumentException` → `GlobalExceptionHandler:116-128` maps to `BAD_REQUEST`; `FinanceRepairService` dry-run + never deletes; spot-check `FinanceValidationTest` 11/0, `FinanceControllerTest` 26/0 (incl. `isBadRequest`), `FinanceRepairServiceTest` 4/0 |
| 8 — memory retrieval fix real (not mock) | **SUPPORTED** (evidentiary caveat, see M1) | `MemoryService.search` now RRF-fuses note-store into `/search`; unit `MemoryServiceNoteRetrievalTest` green in-reactor (`reactor-3x-run3.log:14517-14531`, module 282/0); Docker-gated `MemoryNoteSemanticSearchPgvectorIntegrationTest` exercises **real pgvector `<=>`** + real scoping — not only unit mocks |
| 10 — voice intents grounded, honest NOT_CONNECTED | **SUPPORTED** | `InternalIntentExecutor` grounds status in real `VoiceReadinessService`; `notConnected(...)`/`voiceStatus`/`aiRuntimeStatus` return `IntentExecution.failure(... success=false, errorCode)`; `IntentExecution` record: `success=false` + real `errorCode` on failure; `InternalIntentExecutorTest` 9/0 in-reactor |
| 4 — reproducibility (compose tracked, declarative endpoints, honest doctor) | **SUPPORTED** | `git ls-files` shows `docker-compose.yml`, `scripts/compose/jarvis-compose.sh`, `infra/docker/*`, `host-endpoints/*.tmpl` tracked; templates use `__NODE_IP__` tokens rendered to `10.110.0.58` (zero hardcoded `192.0.2.1`); doctor surfaces `[ERROR] host-pc-control PLACEHOLDER 192.0.2.1 -> DEAD` |
| 5 — PC-control HONEST (user-blocked, not overstated) | **SUPPORTED** | `gate4-reproducibility.md` + doctor both report `host-pc-control` still on `192.0.2.1` (DEAD); apply is a documented operator step (`--apply` not run, guard-blocked). **Not** claimed working |

**Product-code integrity:** SUPPORTED. `git diff --stat 32c4495..HEAD -- ':!remediation' ':!audit'` is scoped to the sprint gates (audio, finance, memory, voice, infra, compose onboarding, desktop test determinism). The only risk-pattern deletion is `-@Testcontainers` → `@Testcontainers(disabledWithoutDocker = false)`, which is a *strengthening* (fail-loud on missing Docker). No weakened assertions, no `@Disabled`/`@Ignore` additions, no auth/security downgrades.

---

## Rejection-criteria check (all clear)

| Rejection trigger | Result |
|---|---|
| P0 claimed done without real-audio E2E | **Not triggered** — prerecorded-WAV E2E (`AudioCaptureConversionE2eTest`) feeds audio through the real converter and asserts signal preservation; report explicitly says live human-mic is the one thing NOT covered |
| Full build passed by hiding skipped ITs as "tested" | **Not triggered** — ITs are `@Tag("integration")`, excluded from the default reactor (not counted as run); the 7 in-reactor skips are desktop env-conditional (`JarvisPathsProjectRoot*` ×6, `ScreenSnapshotTest` ×1); real container coverage runs under `-Pverify` where `disabledWithoutDocker=false` makes a missing Docker FAIL, never silently skip |
| PC Control claimed working via mocks | **Not triggered** — reported as DEAD / operator-apply-required |
| Statuses based only on health | **Not triggered** — voice intents distinguish query-success from component-health and return `success=false` honestly |
| Tests pass only in isolation (desktop flakes) | **Not triggered** — `27a315e` fixes a real JVM-global HTTP keep-alive static-init socket-pool leak; `1d574f3`/`c9684dd` re-assert + clear latched error each poll to defeat a post-cleanup `runLater` race. Assertions unchanged; desktop is green in-reactor all 3 runs |

---

## Findings by severity

### BLOCKER — 0
### HIGH — 0

### MEDIUM — 2

**M1 (Gate 8) — pgvector paraphrase-recall IT execution is claimed but not captured in the evidence set.**
`gate8-memory.md:145-149` asserts `MemoryNoteSemanticSearchPgvectorIntegrationTest` ran green against real `pgvector/pgvector:pg16` (`Tests run: 2 … ~166s`). The test EXISTS, is correctly Docker-gated (`disabledWithoutDocker = true`, `@Tag("integration")`), and is genuinely real (real Postgres + real pgvector `<=>` operator + the real retrieval-scoping fix; only the embedding-service is a deterministic in-process stub — a legitimate seam). BUT: it is excluded from the default reactor (the "elephant" lines in `reactor-3x-run3.log:14517-14531` are the *unit* `MemoryServiceNoteRetrievalTest`, not the IT), and `remediation/logs/` contains **no** captured `-Pverify` memory run. Unlike Gate 2 (whose life-tracker container run IS captured in `pverify-life-tracker.log`), Gate 8's container-IT execution rests on the report's word alone. The *verdict* stays SUPPORTED (fix real, IT real, not only mocks); this is an evidence gap on one claim.

**M2 (Gate 2) — "real container ITs execute" is proven only for life-tracker, not the full IT set.**
The captured `-Pverify` evidence covers exactly one shared-container test class (`LifeTrackerIntegrationTest`, 11 tests). The planner Postgres ITs (`disabledWithoutDocker = true`) and the memory pgvector IT are not captured executing under `-Pverify`. Commit `9f72b28` itself documents that planner's 4 per-class Postgres containers timed out under this workstation's load (which is *why* the default failsafe group was set to `__no_containers__`). Gate 2's specific ask (life-tracker real container) is fully met; container-IT *breadth* is the caveat.

### LOW — 2

**L1 (Gate 4)** — `jarvis doctor` prints `[ERROR]` lines but still exits 0 (self-flagged in `gate4-reproducibility.md:157`). Not CI-gating until it exits non-zero on ERROR.

**L2 (Gate 4)** — `infra/k8s/base/host-tts-daemon/host-tts-daemon.yaml` still hardcodes the stale `10.113.0.176` in its base Endpoints/NetworkPolicy; the render script overrides at apply time, but the base manifest is not de-hardcoded (self-flagged follow-up #1).

---

## Required corrections

**None are merge-blocking.** Recommended to bring evidence in line with claims:

1. **(addresses M1)** Capture and commit the `-Pverify` log for the memory pgvector IT — e.g.
   `mvn -pl apps/memory-service -o -Dspotless.check.skip=true -Pverify failsafe:integration-test failsafe:verify -Dit.test=MemoryNoteSemanticSearchPgvectorIntegrationTest`
   to `remediation/logs/` — OR soften `gate8-memory.md`'s "Tests run: 2 … BUILD SUCCESS" wording to "IT authored + locally observed; capture pending", so the report matches Gate 2's evidentiary standard.
2. **(optional, addresses M2)** Note in the Gate 2 report that captured container-IT execution is life-tracker-only, and that planner/memory container ITs are `-Pverify`-eligible but resource-gated on this host.

---

## Spot-check command results (this review)

- `mvn -pl apps/life-tracker -o -Dspotless.check.skip=true -Dtest=FinanceValidationTest test` → surefire reports: `FinanceValidationTest$ParseMonth` 2/0, `$Currency` 4/0, `$SanitizeCategory` 5/0 (11 total, 0 failures). Adjacent finance suites also green: `FinanceControllerTest` 26/0, `FinanceRepairServiceTest` 4/0, `AdminFinanceControllerTest` 3/0.
- `git ls-files docker-compose.yml scripts/compose/ infra/docker/ scripts/infra/host-endpoints/` → all tracked (compose onboarding path is in git, not just working tree).
- `grep '192.0.2.1|10.110.0.58' scripts/infra/host-endpoints/*.tmpl` → templates carry only `__NODE_IP__` tokens; no hardcoded IPs.
- `git diff 32c4495..HEAD` risk-pattern scan → sole match `-@Testcontainers` = strengthening to `disabledWithoutDocker=false`.
- Reactor confirmation: run3 module `[18/24] Jarvis Memory Service` `Tests run: 282, 0 failures`; `voice-gateway [7/24]` `InternalIntentExecutorTest` 9/0; `AudioCaptureConversionE2eTest` 3/0; `MicrophoneDiagnosticsTest` 2/0.

**Bottom line:** all 8 gates SUPPORTED. Zero BLOCKER/HIGH. Two MEDIUM evidentiary caveats (both on Gate 8/Gate 2 container-IT *execution logging*, not on code correctness) and two LOW self-flagged follow-ups. The sprint's product changes are real, scoped, and honestly reported; the one recommended correction is to capture the memory pgvector IT log so its claim carries the same weight as the life-tracker container evidence.
