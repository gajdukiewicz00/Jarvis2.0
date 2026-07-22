# P0 openWakeWord Sidecar — Microphone Hand-off (Phases 2, 3, 8, 10, 11)

Date 2026-07-22. Scope: `apps/wake-word-service/openwakeword_server.py` and
`test_openwakeword_server.py` only. No Java/Kotlin, no Maven. Changes left in the
working tree (uncommitted).

## Root cause being fixed (Phase 1, runtime-proven)

`remediation/reports/p0-phase1-ownership-proof.md` proved at runtime that the
sidecar's `pause()` suspends inference but keeps the PortAudio/ALSA capture
stream **open** — `fuser` showed the sidecar (`717036m`) still owning raw
`hw:3,0` in the paused state, and `arecord` stayed busy. The raw ALSA capture
device is exclusive, so the desktop's `TargetDataLine.open()` on the same mic
fails and command recording captures nothing. Only `/stop` freed the device.

**Fix: a real hand-off — CLOSE the stream (not just pause) before the desktop
records, then REACQUIRE it after.** That is what this change implements.

## 1. Audio-ownership state machine

A single `audio_state` field (source of truth) with these states:

```
STOPPED → STARTING → LISTENING → WAKE_DETECTED → RELEASING_MIC → MIC_RELEASED
                        ↑                                              │
                        └──────── REACQUIRING_MIC ←────────────────────┘
                                   (via /resume or lease watchdog)
   error branches: RELEASING_MIC ─close fails→ ERROR
                   REACQUIRING_MIC ─reopen fails→ DEGRADED
```

Tracked fields: `stream_open()` (derived from `self._stream is not None` — cannot
lie), `selected_device` (`device`), `_release_token`, plus `_released_at`,
`_release_duration_ms`, `_lease_expiry`, `_lease_timer`.

Transition ownership of `audio_state`:
- All control transitions are set under `self.lock`.
- The capture thread writes only `AUDIO_WAKE_DETECTED` (one atomic attribute
  store) and **never takes `self.lock`** — a control op holds that lock while it
  joins the reader, so taking it on the reader would deadlock.

`COMMAND_OWNED` is defined and is treated as a released state for reacquire
(kept for an explicit desktop-claim signal); the resting released state the
sidecar sets is `MIC_RELEASED`.

## 2. Endpoints

Existing `/start /stop /pause /resume /diagnostics /events /health /devices
/calibrate /self-test` all preserved and still green. Added / updated:

| Method / path | Behavior |
|---|---|
| `POST /release-microphone` | CLOSES the stream, hands the raw device to the desktop. Blocks until: inference loop stopped reading (reader joined); input callback inactive; sounddevice stream **stopped AND closed**; stream reference cleared; state `MIC_RELEASED`. Returns `{success, state:"MIC_RELEASED", streamOpen:false, deviceId, deviceName, releaseToken, releasedAt, releaseDurationMs}`. Idempotent (2nd call → same token, same snapshot). |
| `POST /resume` | Now dual-mode: if `audio_state` is a released state → **reacquire** (open a fresh stream, reset engine buffers, → `LISTENING`); otherwise legacy **unpause** (stream stays open — unchanged, preserves the existing pause/resume tests). Idempotent. |
| `GET /audio-state` | `{state, streamOpen, deviceId, deviceName, releaseToken, listening}`. |

`/release-microphone` and `/resume` run via `run_in_threadpool` (they take the
lock + join a thread) so the event loop stays responsive; `/audio-state` is a
cheap inline read.

## 3. Release-before-event guarantee (Phase 3)

On a model score crossing threshold **inside the capture loop**:

1. `should_accept_wake()` dedup — a duplicate inside the cooldown is suppressed,
   no release, keep listening (`wake.threshold.crossed` logged only for a real
   crossing).
2. `_begin_wake_release()` runs **on the capture thread**: sets
   `audio_state=WAKE_DETECTED`, records the score, spawns a **control thread**
   (`_wake_release_worker`), and `break`s so the reader stops consuming. It does
   **not** close the stream (Phase 10) and does **not** emit.
3. `_wake_release_worker()` (control thread, under `self.lock`):
   `RELEASING_MIC` → `_release_stream_locked()` (join reader → stop → close →
   clear ref → verify) → `MIC_RELEASED`.
4. **Only then** — outside the lock, after `micReleased` is true — it emits the
   `WAKE_DETECTED` event over the `/events` SSE and arms the lease watchdog.

If the close fails, state → `ERROR` and **no event is emitted** (the event never
claims the mic is free when it is not).

Exact wake-event JSON shape (captured from a run):

```json
{
  "type": "WAKE_DETECTED",
  "eventId": "c881c2c95cc54f5ebf5aa7f98cd70ea6",
  "provider": "openwakeword",
  "model": "hey_jarvis",
  "score": 0.95,
  "micReleased": true,
  "releaseToken": "01cf5a4ca07c43fdb1a9f51497da7313",
  "deviceId": 999,
  "device": "fake-mic",
  "source": "openwakeword",
  "timestamp": "2026-07-22T17:06:59.088706+00:00"
}
```

(`device` and `source` are retained for backward compatibility with existing
consumers; the spec-required keys are all present.)

## 4. Lease / watchdog (Phase 8)

On release a lease is created: `release_token` + `_lease_expiry` +
`threading.Timer(LEASE_TIMEOUT_SEC, _lease_expired, args=(token,))`
(`JARVIS_WAKEWORD_LEASE_TIMEOUT_MS`, default **8000ms**). If `/resume` arrives
first, `_reacquire_locked()` cancels the timer. If it fires, the watchdog
auto-reacquires → `LISTENING` and logs `wake.microphone.lease_expired_recovered`.
Stale/duplicate timers are ignored (token + state re-checked under the lock). If
the reopen fails → `DEGRADED` (reacquire) / `ERROR` (close), visible in
`/audio-state`, while `/health` keeps serving `UP`.

## 5. Safe stream close (Phase 10)

`_release_stream_locked()` is the single close path and runs on a **control
thread**: it joins the reader FIRST (so the blocking `stream.read()` has
returned), clears `self._stream` BEFORE closing (so nothing reopens it), then
`stream.stop()` + `stream.close()`, each guarded independently. The capture loop
never closes its own stream. `stop`/`close` are idempotent and reused by the
legacy `_stop_locked()`. Reacquire always opens a **fresh** stream via
`_spawn_capture_locked()` (shared with `start()`); engine buffers are reset
(`openwakeword.Model.reset()`) so a pre-release wake phrase cannot re-trigger.

## 6. Structured logs

Emitted at the right transition points: `wake.threshold.crossed`,
`wake.microphone.release.started`, `wake.microphone.stream.stopped`,
`wake.microphone.stream.closed`, `wake.microphone.released`,
`wake.event.emitted`, `wake.microphone.reacquire.requested`,
`wake.microphone.stream.opened`, `wake.microphone.listening`,
`wake.microphone.lease_expired_recovered`. No raw audio or transcript is logged.

## 7. Tests (Phase 11) — FAKE sounddevice stream, no hardware

Run:
```
.venv-wakeword/bin/python -m pytest apps/wake-word-service/ -q
```
Result: **46 passed** (35 pre-existing kept green + 11 new). Stable across
repeated runs (threading paths re-run 3×, no flakiness).

New tests (all use `RecordingStream` / `HighScoreEngine` fakes):

1. `test_release_microphone_closes_stream` — release stops+closes the fake stream, clears the ref.
2. `test_release_microphone_response_only_after_close` — response returns only once the close is complete.
3. `test_release_and_audio_state_endpoints_report_mic_released` — HTTP: `state==MIC_RELEASED`, `/audio-state` agrees.
4. `test_no_frames_read_after_release` — `reads_after_close == 0`; reader truly stopped.
5. `test_wake_event_has_mic_released_and_token` — wake event has `micReleased:true` + a `releaseToken`; mic already closed when emitted.
6. `test_resume_opens_new_stream_after_release` — reacquire opens a brand-new stream.
7. `test_duplicate_release_is_idempotent` — 2nd release → same token/snapshot.
8. `test_duplicate_resume_is_idempotent` — 2nd resume → no second reopen.
9. `test_lease_expiration_reacquires` — watchdog auto-reacquires + logs `lease_expired_recovered`.
10. `test_release_close_failure_sets_error_health_stays_up` — close failure → `ERROR`, `/health` still `UP`.
11. `test_reacquire_open_failure_sets_degraded` — reopen failure → `DEGRADED`/`ERROR`, `/health` still `UP`.

## Constraints honored

Existing endpoints/behavior preserved; detection model and threshold unchanged;
autostart path untouched; no commit made (working-tree only). Every claim above
is backed by the pytest line: `46 passed`.
