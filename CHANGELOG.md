# Changelog

All notable changes to Jarvis 2.0 are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project aims to follow [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

> **Versioning note:** there are no semantic-version releases yet — the only Git
> tags so far are internal phase markers (`phase2-hygiene-done`,
> `phase3-security-done`, `phase4-cleanup-done`, `platform-consolidation-done`).
> The first versioned release will be **`v0.9.0-rc.1`** (the "Stable MVP"
> release candidate). Everything below is unreleased work on `main`.

## [Unreleased]

### Added

- **openWakeWord wake-word provider** — "Always Listening" now works without a
  Picovoice/Porcupine access key. Added a `WakeWordProviderManager` that owns the
  provider lifecycle, plus pause/resume endpoints and a stop script for the
  Python sidecar (`apps/wake-word-service/`).
- **Wake-word live diagnostics UI** — desktop voice tab gained a live score
  panel, exact-phrase display, a "Test Wake Detection" action, and an honest
  `READY` badge that only lights up when detection is actually wired.
- **Wake-word `/self-test`** endpoint and richer observability for the sidecar.
- **Voice Service Registry** — voice commands now route to every Control Center
  service instead of falling back to a generic LLM refusal.
- **Voice confirmation execution flow** — risk-gated ("Shall I, sir?") actions
  can be confirmed and executed, with audio/text alignment, a universal app
  launcher, YouTube trending, and window-restore commands.
- **Media job store** — file-backed persistent job store is now the default, with
  explicit mock/real provider-mode visibility (`media.*.mode` flags), a
  Postgres-backed async queue, and a reviewable script to fetch/build the opt-in
  real ASR/TTS binaries (ffmpeg / Whisper.cpp / Piper).
- **Vision-security email alerts** — functional SMTP alerts (recipient + SMTP
  env), with an honest `DISABLED` status when unconfigured.
- **Desktop features** — Analytics charts (bar/pie/line + gauges), Planner
  edit/delete/date-picker/plan-modes/recurring, a Media create-job flow, and a
  Memory management UI.
- **Persistent storage** — `/data` PVCs for the sync/agent/media file-backed
  stores so they survive pod restarts.

### Changed

- **Voice always-listening lifecycle hardened** — the loop no longer sticks after
  N commands; added recovery paths, a 50-command soak, filler-word-tolerant regex
  keyword matching, and raised the default wake-word sensitivity.
- **Wake-word device selection** now RMS-verifies input devices and skips dead
  mics; the `/start` probe short-circuits so it no longer overruns the desktop
  client timeout.
- **Documentation honesty pass** — README/STATUS feature-maturity matrix updated
  to mirror the desktop `FeatureMaturityRegistry`; media, vision, and Android
  rows now state plainly what is real vs mock vs hardware-gated.
- **CI** now runs the required workflows on every PR to `main` (no path filter).

### Fixed

- Voice routing regressions (Finance routing, media `PLAY` truth, planner
  consistency, YouTube alias regression, low-confidence guard).
- Media job idempotency and a pause/resume bug.
- Stopped the `END_NOT_ALLOWED` voice-protocol log noise and made TTS status
  reporting distinguish real states.

### Security / Privacy

- **Android privacy-safe defaults** — bank-notification capture is OFF by
  default, the capture whitelist ships empty, raw-text retention defaults to 0
  days, and cleartext traffic is debug-only.

### Infrastructure

- Pinned `voice-gateway` memory to 2Gi to stop OOMKill flapping (STT decode under
  a 1Gi cap was exceeding the limit).
- GitHub Actions made green (trivy pin, kustomize/kubectl bump, vision module
  excluded from the reactor build, desktop-entry guard).

---

[Unreleased]: https://github.com/gajdukiewicz00/Jarvis2.0/commits/main
