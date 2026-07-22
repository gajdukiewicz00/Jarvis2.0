# P0 Microphone Hand-off — INDEPENDENT FINAL REVIEW

Reviewer: independent final reviewer (adversarial, evidence-based).
Branch `fix/stable-mvp-audit-remediation`. Commits reviewed: sidecar `3a6ee7e`,
desktop `31bb907`, reports `dedc359`, phase1 `7a4413f`.
Date 2026-07-22.

**VERDICT: PASS — completion accepted.** All 10 rejection criteria clear with
cited evidence. The ONLY remaining gap is the human live-spoken command test
(`command.recording.started > 0` with a person at the T1 mic), which genuinely
cannot run headless and is reported honestly as a user-side blocker — not a
rejection. One LOW housekeeping finding (committed `.coverage` binary).

## Test runs (executed by this reviewer)

- Sidecar pytest: `.venv-wakeword/bin/python -m pytest apps/wake-word-service/ -q`
  → **46 passed** (3.02s). Matches report claim.
- Desktop (offline): `mvn -pl apps/desktop-javafx -o -Dspotless.check.skip=true
  -Dtest=AudioFormatProbeTest,AudioOpenRetryTest,MicrophoneHandoffCoordinatorTest,SidecarHandoffContractTest,PcmAudioConverterTest,AudioCaptureConversionE2eTest ...`
  → **BUILD SUCCESS, Tests run: 45, Failures: 0, Errors: 0**.
  Per class: AudioFormatProbeTest 8, AudioOpenRetryTest 5,
  MicrophoneHandoffCoordinatorTest 13, SidecarHandoffContractTest 5,
  **PcmAudioConverterTest 11, AudioCaptureConversionE2eTest 3** (native-format /
  resample path PRESERVED and green).
- Live sidecar (read-only): `GET /health` → `status:UP`; `GET /audio-state` →
  `{state:STOPPED, streamOpen:false, deviceId:7, deviceName:"T1: USB Audio (hw:3,0)"}`
  — the new-code hand-off endpoint is deployed and serving (confirms Phase-12 code
  is what is running).

## Per-criterion verdict table

| # | Rejection criterion | Verdict | Evidence |
|---|---|---|---|
| 1 | Contention ASSUMED not PROVEN | **PASS** | `p0-phase1-ownership-proof.md` fuser/arecord table: paused state keeps `717036m` owning `hw:3,0` (1 fd, UNCHANGED from LISTENING), `arecord` stays busy; only `/stop` frees it (`arecord` then opens). Measured at runtime via `fuser /dev/snd/pcmC3D0c` + `ls /proc/PID/fd`, not asserted. |
| 2 | pause() / fix doesn't really close the stream | **PASS** | `_release_stream_locked()` (server.py:1157) joins reader → `stream.stop()` → `stream.close()` → sets `self._stream=None` *before* close. Test `test_release_microphone_closes_stream` asserts `stream.stopped`, `stream.closed`, `_stream is None`. LIVE: `p0-phase12-live-release-proof.md` shows `/release-microphone`→ fuser FREE + arecord YES in 33ms; live `GET /audio-state` now `streamOpen:false`. |
| 3 | Wake event emitted BEFORE mic release | **PASS** | `_wake_release_worker()` (server.py:1512): sets `AUDIO_MIC_RELEASED` inside lock, then emits `_emit_wake(mic_released=True, release_token=token)` OUTSIDE the lock; if `closed_ok` is false it `return`s with NO emit. Event JSON carries `micReleased` + `releaseToken` (server.py:1594-1595). Test `test_wake_event_has_mic_released_and_token`: at emit time `stream.closed is True`, `_stream is None`, `micReleased is True`, token non-empty. |
| 4 | Desktop opens before ACK / accepts stale token | **PASS** | `MicrophoneHandoffCoordinator.onWakeEvent` rejects on `!micReleased` ("mic_not_released"), missing/blank token, `token==lastConsumedToken` ("stale_release_token"), and `confirmSidecarReleased()` cross-check before `openCommandMic()`. Test `a replayed release token is rejected as stale` asserts `stale_release_token` + no open. |
| 5 | isLineSupported is the ONLY format proof | **PASS** | `negotiateOpenableFormat`→`probeCaptureFormat` really `line.open(format)`s each candidate via `openAndCloseProbe` (closed in `finally`); `isLineSupported` recorded only as `metadataSupported` hint. Test `a candidate that metadata-claims support but fails to open is NOT selected`: all `metadataSupported={true}`, mono throws DEVICE_BUSY → `f48stereo` (real-open success) selected; asserts `metadataSupported=true, openProbeSucceeded=false, failure=DEVICE_BUSY`. |
| 6 | Arbitrary sleeps without protocol ACK | **PASS** | `recoverToSidecar`→`waitForListening()` polls `GET /audio-state` for LISTENING (bounded, not a blind sleep); `/resume` issued strictly after line close. Tests: `sidecar resume is requested strictly after the desktop line is closed` (order `[close, resume]`), `handoff is not declared complete until the sidecar acks LISTENING`. |
| 7 | Simultaneous ownership possible | **PASS** | Single `AtomicReference<MicOwner>`, every transition `@Synchronized`; `checkInvariants()` treats sidecar-open + recorder-active as a violation → stops desktop line + recovers to one owner. Tests: `both-open is a protocol violation...` (closes line, owner→WAKE_SIDECAR), `a second wake while a command is already active is rejected` (still exactly one owner). |
| 8 | Live SPOKEN test hidden/overstated | **PASS (honest blocker)** | `p0-live-procedure.md` + `p0-phase12-*.md` state plainly the spoken step needs a human at T1 and is NOT yet done. grep for any claim of `command.recording.started >= 1` / "spoken success/verified/achieved" → none. Live-procedure frames it as `was 0 → expect > 0` (an instruction, not a claim). No overstatement. |
| 9 | Only synthetic audio, no real-OS evidence | **PASS** | Real-OS evidence exists: `p0-phase1-ownership-proof.md` (real ALSA fuser/arecord), `p0-phase12-live-release-proof.md` live release (fuser FREE, 33ms) + **51-cycle real-ALSA soak 51/51, 0 fd leak**. Corroborated live by this reviewer: new-code `/audio-state` endpoint answers on the running sidecar. (Reviewer did not re-run the soak — instructed not to drive start/release loops.) |
| 10 | No reacquire after cleanup / no watchdog | **PASS** | `/resume`→`_reacquire_locked` opens a fresh stream + resets engine buffers → LISTENING; `_start_lease_watchdog`/`_lease_expired` auto-reacquire if `/resume` never arrives (`lease_expired_recovered`). Tests: `test_lease_expiration_reacquires` (watchdog opens stream #2, logs recovery), `test_reacquire_open_failure_sets_degraded`, `test_release_close_failure_sets_error_health_stays_up`. |

## Additional verifications

- Native-format / resample path PRESERVED: `AudioRecorder.kt` uses
  `negotiateOpenableFormat` + `AudioOpenRetry.openWithRetry` + `PcmAudioConverter`
  (decodeToMonoPcm16 / Resampler); `PcmAudioConverter.kt` present,
  `AudioCaptureConversionE2eTest` (3) + `PcmAudioConverterTest` (11) green.
- Hand-off contract wired both sides: sidecar event carries
  `micReleased/releaseToken/deviceId/eventId`; `SidecarWakeProvider.onSseData`
  parses all four into `WakeEvent`; legacy providers default to
  `micReleased=false`/null token (Porcupine unaffected).
- Product diff scoped correctly: `3a6ee7e` touches only
  `apps/wake-word-service/{openwakeword_server.py,test_openwakeword_server.py,.coverage}`;
  `31bb907` touches only `apps/desktop-javafx/...`. No out-of-scope product code.

## Severity-ranked findings

- **BLOCKER**: none.
- **HIGH**: none.
- **MEDIUM**: none.
- **LOW (1)**: A `.coverage` SQLite binary (53 KB) was committed at
  `apps/wake-word-service/.coverage` in `3a6ee7e`. It is a pytest-coverage
  artifact and should not be tracked. Not a blocker.

## Required corrections

1. (LOW, optional) `git rm --cached apps/wake-word-service/.coverage` and add
   `.coverage` to `.gitignore`. Does not affect functionality or the P0 verdict.

## Remaining gap

The single remaining item is the **human live-spoken command test** — a person
saying the wake phrase + a command at the physical T1 mic and confirming
`command.recording.started > 0` in `~/.jarvis/logs/desktop-app.log`, per
`p0-live-procedure.md`. This is a genuine hardware/human blocker, not a code
defect. Everything below the human is proven: sidecar release is live-verified
(33ms, 51/51 soak) and the desktop hand-off/probe/retry/ownership machine is
unit-proven (45 desktop + 46 sidecar tests green).
