# Gate 10 / P8 — Real Voice Intent Integration (voice-gateway)

Branch: `fix/stable-mvp-audit-remediation`
Scope: `apps/voice-gateway` only. No commit (changes left for the lead).

## Problem (audit)

`VoiceCommandActionDispatcher` NO-OPed every `target: internal` intent and returned a canned
success `DispatchResult` (lines 59–72), so voice queries such as "статус сервисов", "статус ии",
"покажи аналитику" and "найди в памяти" spoke the fixed YAML string **regardless of reality**. The
"статус сервисов" answer in particular ("основные сервисы работают штатно, критических сбоев нет")
was ungrounded — no health check was ever performed.

## What changed

A structured executor path now runs for INTERNAL intents. Each executor either calls a REAL signal
and returns grounded data, or — when no backend is reachable from voice-gateway yet — reports
`NOT_CONNECTED` honestly. It never emits a static success string.

### Structured result contract

`org.jarvis.voicegateway.intent.IntentExecution` (record):

| field | meaning |
|---|---|
| `intent` | resolved action name (e.g. `SERVICE_STATUS_SUMMARY`) |
| `service` | logical service targeted (e.g. `service_status`, `ai_runtime`, `analytics`) |
| `success` | whether a real, grounded answer was produced |
| `status` | `OK` / `DEGRADED` / `DOWN` / `NOT_CONNECTED` / `LOCAL` / `ERROR` |
| `message` | ready-to-speak sentence grounded in `data`; `null` for `LOCAL` (keeps static text) |
| `data` | structured facts behind the message (component statuses, `down` list, `connected`, …) |
| `errorCode` | coded reason (prefix before `:`) when `success=false`; `null` on success |
| `correlationId` | request correlation id for tracing |

`InternalIntentExecutor.execute(intent, params, userId, correlationId, ru)` returns an
`IntentExecution`. `VoiceCommandActionDispatcher.mapInternalExecution(...)` maps it onto the shared
`DispatchResult`:
- **LOCAL / null** → resolved but not executed, no override → the rule's static (non-backend) text is kept (unchanged behavior).
- **success** → executed + succeeded, `responseTextOverride = message` (grounded sentence is spoken).
- **failure / NOT_CONNECTED** → executed + failed, `failureReason = errorCode + ": " + message`, and the honest `message` rides along as the spoken override.

`VoiceWebSocketHandler.deliverRuleDispatchOutcome` was given a 1-branch tweak: on the failure path it
now prefers an executor-supplied spoken `responseTextOverride` when present, else the coded failure
phrase. External gateways (planner/finance/vision/pc-control) pass `null` override on failure, so
their behavior is unchanged.

## Intents now grounded in REAL data (4)

Grounded in the live `VoiceReadinessService` snapshot (real STT / TTS / orchestrator / websocket /
rabbit health + the API-gateway route) — the same checks the readiness health indicator uses:

| intent | service | grounding | on unhealthy |
|---|---|---|---|
| `SERVICE_STATUS_SUMMARY` | service_status | full snapshot; message names the DOWN components, never "all stable" | `success=true`, `status=DEGRADED/DOWN`, honest message |
| `DIAGNOSTICS_RUN` | service_status | full snapshot (same as above) | as above |
| `VOICE_STATUS` | voice_control | STT/TTS/websocket components | STT down → `success=false`, `errorCode=VOICE_STT_DOWN` |
| `AI_RUNTIME_STATUS` | ai_runtime | orchestrator health (the LLM runtime is reached only via the orchestrator) | orchestrator down → `success=false`, `errorCode=AI_RUNTIME_DOWN` |

The old canned strings ("работают штатно, критических сбоев нет" / "GPU задействован") are gone for
these; the spoken answer is derived from real health and truthfully reports degradation.

## Intents reported honestly as NOT_CONNECTED (12)

No backend for these is reachable from voice-gateway today (the orchestrator, the only reachable
peer, exposes passthroughs for planner/finance/vision/pc-control/smart-home/panic only — there is no
memory/analytics/insights/wellness/agents/media-jobs/finance-review/sync passthrough). Rather than
fake success, each returns `success=false`, `status=NOT_CONNECTED`, `errorCode=NOT_CONNECTED` and an
honest spoken message ("…пока не подключена к бэкенду; реальные данные недоступны"):

`MEMORY_SEARCH`, `MEMORY_RECENT`, `ANALYTICS_SUMMARY`, `INSIGHTS_SUMMARY`, `LIFE_SUMMARY`,
`SMART_HOME_STATUS`, `PROACTIVE_STATUS`, `SECURITY_AUDIT_RECENT`, `AGENT_STATUS`,
`MEDIA_JOBS_STATUS`, `FINANCE_REVIEW_LIST`, `PAIRING_STATUS`.

> These are the follow-up wiring targets. Wiring any of them "for real" requires a new orchestrator
> `/internal/...` passthrough (out of scope here — voice-gateway cannot reach the backing services
> directly under the NetworkPolicy). Until then the voice answer is truthful.

## Intents left LOCAL (unchanged, legitimately no backend)

Command catalog, privacy/panic toggles, settings, and the `*_CONFIRM` confirmation prompts remain
local no-ops that speak their static text — they are real local actions/prompts, not backend
queries, so they were not touched. (`planner today` and `finance summary` were already REAL via the
existing `PLANNER` / `FINANCE` action targets in `planner.yaml` / `finance.yaml`, unaffected here.)

## Files changed

New:
- `apps/voice-gateway/src/main/java/org/jarvis/voicegateway/intent/IntentExecution.java`
- `apps/voice-gateway/src/main/java/org/jarvis/voicegateway/intent/InternalIntentExecutor.java`
- `apps/voice-gateway/src/test/java/org/jarvis/voicegateway/intent/InternalIntentExecutorTest.java`

Modified:
- `apps/voice-gateway/src/main/java/org/jarvis/voicegateway/rules/VoiceCommandActionDispatcher.java` (INTERNAL branch → executor; `mapInternalExecution`)
- `apps/voice-gateway/src/main/java/org/jarvis/voicegateway/websocket/VoiceWebSocketHandler.java` (prefer honest override on failure path)
- `apps/voice-gateway/src/test/java/org/jarvis/voicegateway/rules/VoiceCommandActionDispatcherTest.java` (+2 INTERNAL tests, constructor arg)
- `apps/voice-gateway/src/test/java/org/jarvis/voicegateway/rules/VoiceCommandActionDispatcherBranchCoverageTest.java` (constructor arg)
- `apps/voice-gateway/src/test/java/org/jarvis/voicegateway/websocket/VoiceWebSocketHandlerConfirmationFlowTest.java` (constructor arg)

## Tests (Docker-free, mocked clients — no live cluster)

`InternalIntentExecutorTest` (Mockito `VoiceReadinessService`) covers:
- grounded success returns structured data (`SERVICE_STATUS_SUMMARY` healthy, `AI_RUNTIME_STATUS` up);
- **service-status reflects an unhealthy component** (STT down → message says "распознавание речи", `status=DEGRADED`, `data.down=[stt]`, NOT "штатно");
- truthful failure `success=false` + `errorCode` when a component is down (`VOICE_STT_DOWN`, `AI_RUNTIME_DOWN`) and when the probe throws (`READINESS_PROBE_FAILED`);
- `NOT_CONNECTED` reported honestly (RU + EN), no readiness call made;
- unknown/local intent → `LOCAL` (static text preserved).

`VoiceCommandActionDispatcherTest` adds: INTERNAL success surfaces grounded message as override;
INTERNAL failure surfaces real `errorCode` as `failureReason` + honest override.

Command (offline, this module only):
`mvn -pl apps/voice-gateway -o -Dspotless.check.skip=true test`

- Affected classes: **Tests run: 30, Failures: 0, Errors: 0, Skipped: 0**
- Full module suite: **Tests run: 776, Failures: 0, Errors: 0, Skipped: 0** — BUILD SUCCESS

## Notes for the lead

- `pom.xml` was left exactly as your uncommitted WIP (the malformed XML comment was fixed in your
  tree mid-session; I did not modify `pom.xml`).
- Locale to the executor is `ru` (matching how the planner/finance gateways hardcode `ru-RU` — the
  dispatcher has no locale in hand); English callers still get a grounded, non-canned sentence.
