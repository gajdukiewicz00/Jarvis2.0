# P0 Phase 12 — Live spoken acceptance procedure (human at the T1 mic)

Everything below the microphone was proven headless (sidecar release live + 51-cycle soak; desktop handoff/probe/retry unit-tested). The ONE remaining step needs a human to speak into T1 — do this on the machine with the desktop app.

## Preconditions
```bash
cd ~/Jarvis/Jarvis2.0 && git checkout fix/stable-mvp-audit-remediation
# rebuild the desktop app + restart the wake sidecar with the new hand-off code:
scripts/stop-wakeword-openwakeword.sh && nohup scripts/run-wakeword-openwakeword.sh >~/.jarvis/logs/wake.log 2>&1 &
curl -s http://127.0.0.1:18095/audio-state   # must return JSON (200) — confirms new code
# launch the desktop app (its normal launcher / .desktop icon)
```

## Steps
1. In the desktop app, select the **T1** mic and enable **Always Listening**.
2. Confirm the sidecar owns T1: `fuser /dev/snd/pcmC3D0c` → shows the sidecar PID.
3. Say the wake phrase (e.g. **"привет Джарвис" / "hey jarvis"** — whatever the model is trained on).
4. Immediately say: **ты тут**.
5. Jarvis should record, transcribe, respond, then return to Always Listening.
6. Repeat with: **открой терминал**, **сделай громче**, **какие планы на сегодня**, **пауза**, **как дела**.
7. Do ~20 live cycles, then confirm Always Listening still works (cycle 21+).

## What to check in `~/.jarvis/logs/desktop-app.log`
The cycle must now show (these were ABSENT before — `command.recording.started` was 0):
```
wake.microphone.release.started
wake.microphone.stream.closed
wake.microphone.released            (micReleased=true)
wake.event.received / accepted
command.audio.open.attempt result=OPENED
command.audio.capture_started
command.recording.started           ← the headline: MUST be > 0 now
command.audio.signal_detected
voice.websocket.audio_sent
stt.final
command.action.completed
command.microphone.line.closed
wake.microphone.reacquire.requested
wake.microphone.listening
microphone.handoff.completed
```
One-line check:
```bash
grep -c 'command.recording.started' ~/.jarvis/logs/desktop-app.log      # was 0 → expect > 0
grep -E 'wake.microphone.(released|listening)|microphone.handoff.completed' ~/.jarvis/logs/desktop-app.log | tail
```

## If it still fails
- `command.audio.open.attempt ... failureReason=DEVICE_BUSY` looping → the sidecar didn't release; check `curl http://127.0.0.1:18095/audio-state` shows `state:MIC_RELEASED, streamOpen:false` right after wake, and `fuser /dev/snd/pcmC3D0c` is empty in that window.
- `failureReason=FORMAT_UNSUPPORTED` on every candidate → the probe log (`probes=[...]`) lists what each format did; send it.
- No wake at all → that's detection, not this fix (say the exact trained phrase).

Report back the `command.recording.started` count + the `stt.final` line and I'll close Phase 12.
