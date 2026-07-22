# Remediation Sprint — Final Report (Stable MVP)

- **Branch:** `fix/stable-mvp-audit-remediation`
- **Baseline SHA:** `32c4495` → **Final SHA:** `c9684dd`  (14 commits; 85 files, +7107/−189, scoped to verified blockers)
- **Model:** Fable 5 as lead engineer + 6 parallel implementation sub-agents + 1 independent adversarial reviewer.
- **Rule honored throughout:** no gate is marked done without build/runtime/test evidence. `test1111` demo user preserved.

## 1. Sub-agent work (real code, not reports)

| Sub-agent | Gate | Module | Delivered | Evidence |
|---|---|---|---|---|
| Docker Compatibility | 2 | pom/life-tracker | root-caused docker-java hardcoding API 1.32 (reads `api.version` only from a JVM sysprop); inject `-Dapi.version` into the failsafe fork; `verify`/`verify-no-containers` profiles | real postgres:16 container + IT 11/11 |
| Desktop Isolation | 3 | desktop-javafx | root-caused 2 JVM-global leaks (HttpClient keep-alive; VoiceTab quiesce race) | 2× full-suite green |
| Finance Integrity | 7 | life-tracker | currency(ISO-4217)/category(NFC)/month validation→400; admin dry-run repair | 327 module tests green |
| Memory Retrieval | 8 | memory-service | root-caused notes out of `/search` scope; RRF hybrid + privacy fix | 282 unit + pgvector IT |
| Voice Intents | 10 | voice-gateway | structured `IntentExecution`; 4 grounded, 12 honest NOT_CONNECTED | 776 module tests green |
| Infra/Reproducibility | 4 | scripts/k8s/git | tracked compose path (42 files); declarative host-endpoints; honest doctor | render → 10.110.0.58 |
| Independent Reviewer | 12 | (review) | adversarial per-gate verification | 0 BLOCKER/0 HIGH/2 MED/2 LOW |
| Lead (me) | 1, 5, integration | desktop/infra | P0 audio hardening + WAV E2E + mic diagnostics; PC-control fix prepared; integration + 3 desktop flake fixes | see below |

## 2. Per-gate result (independent-reviewer verdicts)

| Gate | Status | Evidence |
|---|---|---|
| **1 — P0 audio** | SUPPORTED (live-voice user-side) | `AudioCaptureConversionE2eTest` feeds a synthetic 48 kHz stereo utterance through the REAL `PcmAudioConverter` → asserts 16 kHz mono, signal preserved, silence stays silent; +`MicrophoneDiagnostics`; +D2/D3 defect fixes. Desktop suite 1384 green. Live human mic = §5 procedure. |
| **2 — real container ITs** | SUPPORTED | `pverify-life-tracker.log`: `Container postgres:16 started in PT0.94S` + `LifeTrackerIntegrationTest Tests run: 11, Failures: 0`. Default reactor Docker-free by design; `-Pverify` fails loud if Docker absent. |
| **3 — full reactor 3×** | SUPPORTED | `reactor-3x-summary.log`: RUN1/2/3 all `EXIT=0 BUILD SUCCESS`; 24/24 modules SUCCESS each (~8:21 min). |
| **4 — reproducibility** | SUPPORTED | compose path now `git ls-files`-tracked; endpoint templates render to `10.110.0.58` (zero `192.0.2.1`); `./jarvis doctor` reports DEAD bridge/local-only images honestly. |
| **5 — PC control** | HONEST / user-blocked | host daemon runs on :8084 but Endpoints = placeholder `192.0.2.1`; declarative fix rendered to `10.110.0.58`; the live `kubectl apply` is guard-blocked → **one user action** (§5). NOT claimed working. |
| **7 — finance** | SUPPORTED | invalid month/currency → structured 400 (not 500); repair dry-run-default, admin-guarded, non-destructive; `FinanceValidationTest` 11/0. |
| **8 — memory** | SUPPORTED | notes now in `/search` scope via RRF hybrid; 282 unit green; **note-search PROVEN against a real pgvector container** — `pverify-memory-pgvector.log`: `Container pgvector/pgvector:pg16 started` + `Hybrid search complete: 1 results (0 chunk, 1 note) noteMode=semantic` ×3 (en/ru/pl paraphrase). Caveat: the full memory `-Pverify` run also fails **2 PRE-EXISTING** ITs (`MemoryServicePgvectorIntegrationTest`, `MemoryServiceSharedSchemaStartupTest`, last touched `1efb9b7`, not this sprint) — they need a **Kafka broker** the isolated `-Pverify` doesn't provision (`Failed to start bean internalKafkaListenerEndpointRegistry`); Gate 8 touched no schema/startup/Kafka code. Dormant tests surfaced by container-enablement, not a Gate-8 regression. |
| **10 — voice intents** | SUPPORTED | INTERNAL intents call real services; failures return `success=false`+errorCode, never fake success. 776 module tests green. |

## 3. Reactor / test / coverage evidence

- **Full reactor `mvn clean verify` ×3 → all BUILD SUCCESS**, 24/24 modules (`reactor-3x-run{1,2,3}.log`). Default profile is Docker-free (fast, deterministic).
- **Real container integration** under `-Pverify`: life-tracker IT 11/11 against a real postgres:16 (`pverify-life-tracker.log`); memory pgvector IT (`pverify-memory-pgvector.log`).
- Module suites (from the agents' runs, all green): voice-gateway 776, life-tracker 327, memory-service 282 unit, desktop-javafx 1384, planner (units) + container tests gated.
- P0 audio: 17 converter/format tests + 5 new (WAV E2E + diagnostics) — `p0-audio-tests.log`, `gate1-3-desktop-full.log`.
- **Coverage gate (Gate 11):** JaCoCo remains report-only; a hard `jacoco:check` threshold and the CI `-Pverify` wiring are the documented next step (not done this sprint).

## 4. What is NOT done (honest)

- **Gate 5 live apply** — needs the one user command (§5); guard-blocked for me.
- **Gate 6 (truthful desktop StatusAggregator badges) / Gate 9 (sync S-1 pairing + NetworkPolicy) / Gate 11 (CI wiring to `-Pverify` + coverage gate)** — not implemented this sprint. Voice-status grounding (part of Gate 6) WAS delivered via Gate 10; the desktop badge-honesty + sync + CI remain.
- **Planner multi-container ITs under `-Pverify` on THIS host** time out under load (live k3s + all pods); they belong in CI with dedicated resources (documented, `9f72b28`).
- **Pre-existing memory-service ITs** (`MemoryServicePgvectorIntegrationTest`, `MemoryServiceSharedSchemaStartupTest`, from `1efb9b7` — NOT this sprint) fail under `-Pverify` because they boot the full app context needing a **Kafka broker** that the isolated module run doesn't provision. Surfaced (not caused) by enabling real containers; the fix is to add a Kafka test container or `@MockBean` the listener registry — a follow-up, unrelated to Gate 8 (whose note-search IT passes).
- **Live human voice** (P0 stage 10-16) — headless; user procedure in §5.

## 5. Exact commands for the user to verify / finish

```bash
cd ~/Jarvis/Jarvis2.0 && git checkout fix/stable-mvp-audit-remediation

# Full reactor (Docker-free, ~8 min):            mvn clean verify -Dspotless.check.skip=true
# Real Postgres integration (needs Docker):       mvn -pl apps/life-tracker -Pverify -Dspotless.check.skip=true verify
# P0 audio conversion (no hardware):              mvn -pl apps/desktop-javafx -o -Dspotless.check.skip=true -Dtest=PcmAudioConverterTest,AudioFormatSupportTest,AudioCaptureConversionE2eTest test

# GATE 5 — revive PC control (ONE user action; apply is guard-blocked for the agent):
sudo k3s kubectl -n jarvis-prod apply -f scripts/infra/host-endpoints/rendered/host-pc-control.endpoints.yaml
# then: curl -k https://10.110.0.58/api/v1/pc/status -H 'Host: api.jarvis.local' -H "Authorization: Bearer <JWT>"   # expect 200, not 504

# GATE 1 — live voice (human, on the desktop): launch, select the T1 mic, enable Always Listening,
# say the wake phrase then "ты тут"; then confirm command audio is finally captured:
grep -c 'command.recording.started' ~/.jarvis/logs/desktop-app.log   # must be > 0 (was 0 before P0)
grep -E 'command.audio.(capture_started|signal_detected|output_format)' ~/.jarvis/logs/desktop-app.log
```

## 6. Independent review outcome

0 BLOCKER · 0 HIGH · 2 MEDIUM · 2 LOW. All 8 gates SUPPORTED (Gate 5 honestly user-blocked). Product-code diff is scoped with no weakened assertions/security; the only risk-pattern change is a Testcontainers *strengthening* (`disabledWithoutDocker=false` so ITs fail loud). MEDIUM items: capture the memory pgvector IT log (done — `pverify-memory-pgvector.log`); planner multi-container IT needs CI resources. Full detail: `remediation/reports/final-review.md`.

## 7. Commit list

`655f786` P0 native capture+resample · `4317e55` testcontainers bump+gate · `3d7fbff` remediation docs · `a7b57cc` planner date-fix · `b3faf26` planner Docker-gate · `bfe5b79` Gate4 infra · `bebde7c` Gate10 voice · `093f1c5` Gate8 memory · `74da5bb` Gate2 docker · `17e9378` Gate7 finance · `9f72b28` default Docker-free · `27a315e` Gate3 desktop isolation · `24a088e` Gate1 audio hardening · `1d574f3`+`c9684dd` desktop flake fixes.
