# P0 Phase 12 (partial) — LIVE sidecar release proof (2026-07-22, new-code sidecar PID 3352657)
| Step | ALSA owner (fuser) | arecord can open |
|---|---|---|
| /start T1 → LISTENING | 3352657 (sidecar) | NO (busy) |
| POST /release-microphone → {state:MIC_RELEASED, streamOpen:false, releaseDurationMs:33} | FREE (none) | **YES** (desktop can now open) |
| POST /resume → reacquire | 3352657 (sidecar) | NO (busy) |
| POST /stop | FREE | YES |

CONCLUSION: unlike pause() (Phase 1: keeps the stream), the new /release-microphone truly closes the raw ALSA stream in ~33ms so the desktop can open T1; /resume reacquires. Contention is resolved at the OS level. Remaining: the live SPOKEN test (human at T1) — see p0-live-procedure.md.

## 50-cycle hand-off soak (live sidecar, real ALSA)
51 cycles of /start → /release-microphone → (ALSA free) → /resume → (ALSA owned):
- release→ALSA-free: **51/51**; resume→ALSA-owned: **51/51**; failures: **0**
- sidecar fd count before=15 after=15 → **no fd/stream leak**; cycle 51 starts cleanly.
