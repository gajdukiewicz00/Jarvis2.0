# Audit Environment (recorded BEFORE audit work, 2026-07-21)

## Repository baseline
- Repo: /home/kwaqa/Jarvis/Jarvis2.0 (local clone; remote gajdukiewicz00/Jarvis2.0)
- Baseline branch: fix/openwakeword-provider-architecture
- Baseline commit: c4df48741b8a0aa2e1e7e6b48a48ae77c0cf2dd2 (2026-07-20 "fix(wake): record the command from the real wake mic...")
- Audit branch: audit/full-project-verification (created from baseline HEAD)
- Working tree at audit start: 1 modified tracked file (`jarvis`), 18 untracked paths
  (docker-compose.yml, .env.example, infra/docker/, scripts/compose/, scripts/github/,
  LICENSE, CONTRIBUTING.md, CODE_OF_CONDUCT.md, CHANGELOG.md, ROADMAP.md,
  .github/{ISSUE_TEMPLATE,dependabot.yml,project-bootstrap,pull_request_template.md},
  docs/one-command-startup.md, .editorconfig, .gitattributes, .coverage).
  These are PRE-EXISTING uncommitted artifacts from earlier sessions — part of the baseline,
  NOT produced by this audit. The audit commits only files under audit/.

## Host
- OS: Ubuntu 24.04.4 LTS, kernel 6.17.0-35-generic, x86_64
- CPU: i7-12700KF (20 threads), RAM 46 GiB (≈19 GiB available at start)
- GPU: NVIDIA RTX 5070, driver 595.71.05, 12227 MiB
- Java: OpenJDK 21.0.11; Maven 3.8.7; Python 3.12.3
- Docker 29.4.1, Compose v5.1.3; k3s v1.34.5+k3s1 (cluster jarvis-prod live)
- Audio capture cards: PCH (hw:0,0 / hw:0,2), C4K webcam (hw:1,0 — mic known hardware-dead), T1 (hw:3,0)
- GUI: X11 DISPLAY=:1 available. NO human present to speak into a microphone → live spoken
  wake-word/STT tests are BLOCKED BY ENVIRONMENT (automated/prerecorded paths only).
- Ports bound at start: 53 631 5000(registry) 6443(k3s) 8084 8094(vision host) 10010 1024x-1025x(k3s)
  12717 18080(LLM daemon) 18090(TTS daemon) 18095(wake sidecar) 41123 45241

## Trust rules in force
Previous agent reports, README claims, UI badges, health endpoints, test names and commit
messages are treated as UNVERIFIED until independently confirmed in this audit.
