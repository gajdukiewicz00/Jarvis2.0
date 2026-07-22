# P0 Desktop — microphone hand-off (Phases 4–7 + 11)

Date 2026-07-22. Module `apps/desktop-javafx` (Kotlin), branch `fix/stable-mvp-audit-remediation`.
Build: `mvn -pl apps/desktop-javafx -o -Dspotless.check.skip=true test`. Changes are in the working
tree, NOT committed.

Root cause (proven at runtime in `p0-phase1-ownership-proof.md`): the wake sidecar keeps the raw
ALSA `hw:x,0` stream **mmap-open even when "paused"**, so the desktop's `TargetDataLine.open()` on the
same exclusive device fails with `LineUnavailableException`; and `Mixer.isLineSupported()` returned
TRUE for a 48000/mono format that then **failed to open**. The fix is a real hand-off (sidecar CLOSES
the stream, hands a token, desktop opens, then reacquires) plus a real-open format probe.

## Shared hand-off contract (implemented on the desktop side to match the sidecar agent)

- SSE `WAKE_DETECTED` now carries `micReleased`, `releaseToken`, `deviceId`, `eventId` — parsed in
  `SidecarWakeProvider.onSseData` into `WakeEvent` (new fields default so Porcupine/legacy still
  compile).
- `WakeSidecarClient` gained `releaseMicrophone(): ReleaseMicrophoneResult?` and
  `audioState(): AudioStateSnapshot?` (both default-null so every existing fake/impl still satisfies
  the interface); implemented over okhttp in `OkHttpWakeSidecarClient` against `POST
  /release-microphone` and `GET /audio-state`. `resume()` (POST /resume) already existed.
- Base URL `127.0.0.1:18095` — the existing `OkHttpWakeSidecarClient` is reused/extended.

## Phase 5 — real-open format probe (`AudioFormatSupport`)

Selection now **actually opens** each candidate (bounded, closed immediately in a `finally` — never
left open) and picks only one that truly opens; `isLineSupported` is a recorded hint, never the sole
proof. `negotiateOpenableFormat(mixer)` builds the candidate matrix and probes it; `AudioRecorder`
uses it instead of the old `isLineSupported`-only path.

Candidate order (never assumes T1 is mono): **advertised native → 48000/mono/S16LE →
48000/stereo/S16LE → 44100/mono → 44100/stereo → other** (32k/16k/8k × mono/stereo), deduped.

Open-failure classification (`classifyOpenFailure`), mapped from the thrown exception:

| Class | Mapped from |
|---|---|
| `FORMAT_UNSUPPORTED` | `IllegalArgumentException` (format genuinely wrong) |
| `DEVICE_BUSY` | `LineUnavailableException` incl. its generic "not supported"; msgs "busy"/"resource temporarily unavailable"/"in use"/"already open" — **the transient/retryable class** |
| `PERMISSION_DENIED` | `SecurityException`; "permission"/"access denied" |
| `DEVICE_DISCONNECTED` | "no such device"/"disconnected"/"not present"/"no such file" |
| `PROVIDER_ERROR` | "provider"/SPI mismatch |
| `UNKNOWN_OPEN_FAILURE` | anything else |

Each probe emits a `CandidateProbe{format, metadataSupported, openProbeSucceeded, failure}`; the full
list is logged (`command.audio.format_probe`).

## Phase 6 — bounded open retry (`AudioOpenRetry`, used by `AudioRecorder`)

After a probed format is chosen, the *real* capture open retries **TRANSIENT `DEVICE_BUSY` only**
(the sidecar released the device milliseconds earlier and the kernel is still tearing down) with
backoff **0/50/100/200/400 ms** (~≤2 s total). A permanent `FORMAT_UNSUPPORTED` returns on the first
attempt — never spun on. Each attempt logs
`command.audio.open.attempt attempt=.. format=.. elapsedMs=.. result=.. failureReason=..`. `sleeper`/
`clock` are injected into `AudioRecorder` so the policy is unit-tested with a fake exclusive device.

## Phase 4 — `MicrophoneHandoffCoordinator` (ownership state machine)

Owners: `NONE / WAKE_SIDECAR / TRANSFERRING_TO_DESKTOP / COMMAND_DESKTOP / TRANSFERRING_TO_SIDECAR /
ERROR` — exactly one at a time (`AtomicReference`, all transitions `@Synchronized`).

`onWakeEvent(event)` (Phase 4 gate): reject (NO capture) when a command is already active, OR
`micReleased != true`, OR the `releaseToken` is missing/blank, OR the token equals the
last-consumed one (stale/replay), OR the sidecar's `audioState` still shows `streamOpen==true` (one
explicit `releaseMicrophone` is attempted first). On acceptance: `TRANSFERRING_TO_DESKTOP` → open the
command mic → `COMMAND_DESKTOP` (consume the token) → `checkInvariants()`. If the open fails, ownership
is handed straight back to the sidecar (never stranded).

`checkInvariants()`: `COMMAND_DESKTOP ⇒ sidecar streamOpen==false & recorder active`; **both-open ⇒
protocol violation → stop the desktop line + recover to a single owner + log**.

## Phase 7 — completion / reacquire (every terminal path)

`onCommandComplete(reason)` (idempotent): stop+close+verify the desktop line
(`command.microphone.release.started`, `command.microphone.line.closed`), owner →
`TRANSFERRING_TO_SIDECAR`, POST `/resume` (`wake.microphone.reacquire.requested`) **only after** the
line is closed, wait (bounded) for `audioState` LISTENING (`wake.microphone.stream.opened`,
`wake.microphone.listening`), owner → `WAKE_SIDECAR` (`microphone.handoff.completed`). If LISTENING is
never acked, ownership is **still relinquished** so the sidecar can self-recover — the device is never
held hostage.

## VoiceSession / VoiceTab wiring

The coordinator is stood up **only for SIDECAR-backed always-listening** (openWakeWord / Vosk) in
`applySelectionOutcome`; it stays `null` for Porcupine/manual/off, so those paths are byte-for-byte
unchanged (zero regression surface). Wiring points in `VoiceTab`:

- The wake callback now threads the accepted `WakeEvent` to `onWakeAccepted(event)`, which runs the
  Phase-4 gate `micHandoff.onWakeEvent(event)` **before** `voiceSession.startSession(...)` — a
  rejected hand-off means NO capture and a re-arm.
- The real mic open/close stays in `VoiceSession`'s `onStartRecording`/`onStopRecording` callbacks
  (`startRecordingInternal`/`stopRecordingInternal` → `AudioRecorder`, which now uses the Phase 5
  probe + Phase 6 retry). The coordinator owns the ownership state machine, the token gate, and the
  sidecar reacquire + LISTENING wait.
- `onEnableWakeWord` is VoiceSession's single idempotent re-arm chokepoint (it already runs after
  `recoverToWakeListening` has stopped the recorder). Phase 7 routes it through
  `micHandoff.onCommandComplete(...)` on a daemon thread (so the bounded LISTENING poll never blocks
  the FX/scheduler thread) — covering success, no-speech, STT/processing timeout, WS failure, action
  failure, cancel, TTS failure, watchdog recovery, and shutdown, since every one of those funnels
  through that same chokepoint.
- Teardown (`resetAlwaysListeningStateImmediate`, `applyManualOnlySafeState`) resets and nulls the
  coordinator.

## Ownership-invariant summary

- One owner at a time (enum is single-valued; every transition `@Synchronized`).
- A wake while `COMMAND_DESKTOP`/`TRANSFERRING_TO_DESKTOP` → rejected (`command_already_active`).
- `COMMAND_DESKTOP` requires sidecar `streamOpen==false`; a sidecar stream still open at wake →
  rejected (`sidecar_stream_still_open`).
- Both-open detected by `checkInvariants()` → desktop line stopped + recover to `WAKE_SIDECAR`.
- Open failure or unacked reacquire → ownership always relinquished to the sidecar (never stuck).

## Probe failure-classes

`FORMAT_UNSUPPORTED` (permanent), `DEVICE_BUSY` (transient/retryable), `PERMISSION_DENIED`,
`DEVICE_DISCONNECTED`, `PROVIDER_ERROR`, `UNKNOWN_OPEN_FAILURE`.

## Phase 11 tests (new, all green)

| File | Tests | Scenarios |
|---|---|---|
| `audio/AudioFormatProbeTest.kt` | 8 | (4) real-open overrides a misleading `isLineSupported`; (5) DEVICE_BUSY ≠ FORMAT_UNSUPPORTED; candidate order / not-mono; classify mapping |
| `audio/AudioOpenRetryTest.kt` | 5 | (6) transient retries then succeeds; (7) permanent no-retry; bounded schedule |
| `service/MicrophoneHandoffCoordinatorTest.kt` | 13 | (1) no micRelease→reject; (2) fresh token→capture; (3) stale→reject; (8) cleanup closes line; (9) resume only after close; (10) complete only after LISTENING; (11) open-fail/crash→sidecar recovers; (12) no simultaneous owners + both-open violation |
| `service/wake/SidecarHandoffContractTest.kt` | 5 | release-microphone / audio-state round-trips; SSE parse of micReleased/releaseToken/eventId |

Per-class (surefire): AudioOpenRetryTest 5/0/0, AudioFormatProbeTest 8/0/0,
MicrophoneHandoffCoordinatorTest 13/0/0, SidecarHandoffContractTest 5/0/0.

## Full-module results (offline, run twice)

- Baseline (before changes): `Tests run: 1384, Failures: 0, Errors: 0, Skipped: 7` — BUILD SUCCESS.
- Run 1 (after changes): `Tests run: 1415, Failures: 0, Errors: 0, Skipped: 7` — BUILD SUCCESS.
- Run 2 (after changes): `Tests run: 1415, Failures: 0, Errors: 0, Skipped: 7` — BUILD SUCCESS.

(+31 new tests; the pre-existing ~1384 stay green, no new flake across two runs.)

## Files changed

Main:
- `audio/AudioFormatSupport.kt` — Phase 5 probe (classify, candidate matrix, `probeCaptureFormat`,
  `negotiateOpenableFormat`); existing pure selectors preserved.
- `audio/AudioOpenRetry.kt` (new) — Phase 6 bounded retry.
- `audio/AudioRecorder.kt` — uses the probe + retry; `sleeper`/`clock` seams; preserves the
  native-format capture + `PcmAudioConverter` downmix/resample.
- `service/MicrophoneHandoffCoordinator.kt` (new) — Phase 4/7 ownership machine.
- `service/wake/WakeSidecarClient.kt` — `ReleaseMicrophoneResult`, `AudioStateSnapshot`,
  `releaseMicrophone()`, `audioState()` (default-null).
- `service/wake/OkHttpWakeSidecarClient.kt` — implements the two new endpoints.
- `service/wake/WakeWordProvider.kt` — `WakeEvent` hand-off fields (defaults).
- `service/wake/SidecarWakeProvider.kt` — SSE parse of the hand-off fields.
- `ui/tabs/VoiceTab.kt` — coordinator lifecycle + Phase-4 wake gate + Phase-7 completion routing
  (sidecar providers only).

Tests (new): `audio/AudioFormatProbeTest.kt`, `audio/AudioOpenRetryTest.kt`,
`service/MicrophoneHandoffCoordinatorTest.kt`, `service/wake/SidecarHandoffContractTest.kt`.
