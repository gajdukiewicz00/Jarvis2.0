# P0 — Wake→command microphone hand-off: COMPLETION REPORT

Branch `fix/stable-mvp-audit-remediation`. Commits: `7a4413f` (phase1 proof), `3a6ee7e` (sidecar), `31bb907` (desktop), `dedc359` (reports), `397984c` (hygiene). Independent review: `p0-final-review.md` — **0 BLOCKER / 0 HIGH / 0 MEDIUM / 1 LOW (fixed)**, all 10 rejection criteria PASS.

## Root cause (proven at runtime, not assumed)
The openWakeWord sidecar owns the raw ALSA device `hw:3,0` (T1) continuously for Always Listening. Its `pause()` suspends inference but does **not** close the capture stream — so the desktop's `TargetDataLine.open()` on the same exclusive device fails with `LineUnavailableException`, and `command.recording.started` stayed 0. Measured (`fuser`/`/proc/fd`/`arecord`): LISTENING and paused both keep the sidecar owning the device; only `/stop` frees it. Secondary: `Mixer.isLineSupported()` returned true for `48000/mono` which then failed to `open()`.

## The fix — explicit microphone hand-off
**Sidecar (Python, `apps/wake-word-service`):** 10-state ownership machine; `POST /release-microphone` truly stop()+close()s the stream on a control thread (never in the audio callback), returns `{state:MIC_RELEASED, streamOpen:false, releaseToken, releaseDurationMs}`; the `WAKE_DETECTED` event is emitted **only after** the mic is released and carries `micReleased:true`+`releaseToken`; `POST /resume` reacquires a fresh stream; `GET /audio-state`; an 8 s lease watchdog auto-reacquires if `/resume` never arrives. Detection model/threshold untouched.

**Desktop (Kotlin, `apps/desktop-javafx`):** `AudioFormatSupport.negotiateOpenableFormat` picks a format by **real `line.open()` probe** (isLineSupported is a hint only), classifying failures (FORMAT_UNSUPPORTED / DEVICE_BUSY / …); `AudioOpenRetry`/`AudioRecorder` retry only TRANSIENT DEVICE_BUSY with bounded backoff (0/50/100/200/400 ms); `MicrophoneHandoffCoordinator` enforces a single owner (NONE/WAKE_SIDECAR/TRANSFERRING/COMMAND_DESKTOP/…), verifies `micReleased`+fresh token before opening, and on every completion path closes the line → `/resume` → waits for `/audio-state` LISTENING. The existing native-format capture + `PcmAudioConverter` downmix/resample is preserved and hardened.

## Evidence
| Layer | Proof |
|---|---|
| Contention | `p0-phase1-ownership-proof.md`: fuser/arecord table (pause keeps stream; /stop frees) |
| Sidecar unit | **46 pytest** (35 kept + 11 new) |
| Sidecar LIVE | `/release-microphone` freed the real ALSA device in **33 ms** (fuser empty, arecord opens) where pause did not |
| Hand-off soak | **51/51 cycles** release→free / resume→owned, **0 fd leak**, cycle 51 clean |
| Desktop unit | 31 new hand-off/probe tests + full desktop suite **1415, 0 failures** |
| Conversion preserved | `PcmAudioConverterTest` 11 + `AudioCaptureConversionE2eTest` 3 green |
| Independent review | 10/10 criteria PASS |

## The ONE remaining step (genuine external blocker)
A human must speak into T1 to produce `command.recording.started > 0` live — impossible headless. Exact procedure + expected logs in `p0-live-procedure.md`. Everything below the human utterance is proven. Rebuild the desktop app + restart the sidecar with this branch's code first (the currently-running sidecar was already restarted with the new code, PID confirmed serving `/audio-state`).
