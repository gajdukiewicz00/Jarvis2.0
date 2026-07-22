# P0 Phase 1 — Microphone ownership PROVEN at runtime

Date 2026-07-22. Sidecar PID 717036 (openwakeword_server, `.venv-wakeword`), device T1 `hw:3,0` (ALSA card 3, mono, S16_LE, 44100–96000 Hz). Driven via the sidecar HTTP API (`:18095`); probes: `fuser /dev/snd/pcmC3D0c`, `ls -l /proc/717036/fd | grep snd`, `arecord -D plughw:3,0 -f S16_LE -c1 -r48000`.

| State | Trigger | Sidecar stream open (fuser / fd) | Desktop line open | ALSA owner | arecord can open |
|---|---|---|---|---|---|
| A stopped | baseline | false (0 fd) | false | none | **YES** |
| C LISTENING | `POST /start {device:7}` | **true (717036m, 1 fd)** | false | **sidecar** | **NO (busy)** |
| D provider **paused** | `POST /pause` | **true (717036m, 1 fd) — UNCHANGED** | false (open attempt fails) | **sidecar (still)** | **NO (busy) — UNCHANGED** |
| F stopped | `POST /stop` | false (0 fd) | false | none | **YES** |

## Conclusion (root cause CONFIRMED, not assumed)
`pause()` suspends inference but **does not close/release the PortAudio/ALSA capture stream** — the sidecar still owns the raw `hw:3,0` device (mmap, `717036m`) in the paused state. The raw ALSA capture device is exclusive, so the desktop's `TargetDataLine.open()` on the same T1 fails with `LineUnavailableException` — exactly the 2026-07-22 18:34 desktop log (`command.recording.started` = 0). Only `POST /stop` frees the device (`arecord` then opens it).

**Therefore the fix is a real microphone hand-off: the sidecar must CLOSE the stream (not just pause) before the desktop opens the device, and reacquire after the command.** The desktop must also probe formats by real `open()` (Phase 5) since `isLineSupported()` returned true for the format that failed to open. Both are implemented in Phases 2–7.
