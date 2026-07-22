# Roadmap

This roadmap is deliberately **honest, not aspirational** — the same principle
the README and `docs/STATUS.md` follow. It reflects the *actual* state of the
code as tracked in [`docs/COMPONENT_STATUS.md`](docs/COMPONENT_STATUS.md),
[`docs/CAPABILITIES.md`](docs/CAPABILITIES.md), and the desktop
`FeatureMaturityRegistry`. Where something is "done in code but not verified
live" or "hardware-gated," this says so.

Checkboxes mark **trackable, shippable items**. Aspirational themes and
research directions are listed as plain bullets, not checkboxes, so nobody
mistakes a wish for a commitment.

## Legend

- **Completed** — implemented, tested, and exercised at least once on `main`.
  A checked box here does **not** promise it was re-verified against the current
  live cluster (the cluster is periodically down between sessions).
- **In progress** — actively being worked or partially wired.
- **Planned** — scheduled for a named release; not started or not finished.
- **Research** — being investigated; may or may not ship.
- **Out of scope** — explicitly *not* planned for the v1.x line.

Target release order: **v0.9 (Stable MVP) → v1.0 (Daily-use) → v1.1 (AI + memory)
→ v1.2 (Smart-home + media) → Later**. The first tagged release will be
`v0.9.0-rc.1`.

---

## Completed (on `main`)

Core assistant loop and platform, code-complete and exercised:

- [x] Auth: registration/login (BCrypt + signed JWT), refresh-token rotation
      with reuse detection, service-to-service `X-Service-Token`
- [x] API gateway (REST + WebSocket, JWT validation, request logging)
- [x] Local **Qwen3-14B brain** via `host-model-daemon` (llama.cpp on GPU),
      exercised by `smoke-e2e`
- [x] **Semantic memory** (PostgreSQL + pgvector) with unified Obsidian
      note/chunk search, and a 384-dim embedding worker
- [x] Rule-based NLP intent extraction + bounded orchestrator (intent → action)
- [x] **Voice pipeline**: Vosk STT + Piper neural TTS, WebSocket voice loop
- [x] **openWakeWord provider** — "Always Listening" without a Picovoice key,
      with a `WakeWordProviderManager` lifecycle owner, pause/resume, and a
      headless-safe pytest suite
- [x] Always-listening lifecycle hardening (no stick after N commands, recovery,
      50-command soak, filler-word-tolerant matching)
- [x] Voice confirmation flow for risk-gated actions (approve → execute)
- [x] Life-tracker: finance, calendar, time tracking + analytics summaries
- [x] Planner: tasks, reminders, energy-aware ranking
- [x] PC control: real on the host (keyboard/mouse/volume/hotkeys); intentionally
      stubbed in the cluster (`PC_CONTROL_STUB_MODE=true`)
- [x] JavaFX desktop shell + Control Center (builds, unit-tested, 11 routes)
- [x] Observability: Prometheus + Loki + Tempo + Grafana + Alloy, trace-ID
      propagation
- [x] Canonical Kubernetes deploy (`infra/k8s/overlays/prod`) with per-service
      pinned image tags; Kyverno restricted profile + NetworkPolicies + ingress TLS
- [x] 8 GitHub Actions workflows exist (reactor tests, quality gate,
      security/build, k8s-tree drift, image build/sign, desktop-entry guard,
      backend readiness)
- [x] Project-hygiene / community files (this roadmap, CONTRIBUTING,
      CODE_OF_CONDUCT, CHANGELOG, issue/PR templates, Dependabot)

---

## In progress

- [ ] **Wake-word live-mic reliability** — provider is done, but reliably
      picking a working input device across hosts (and Vosk RU fallback accuracy)
      still needs live-mic hardening
- [ ] **Android client** — beta scaffold with privacy-safe defaults; pairing and
      on-device capture are not verified end-to-end
- [ ] **Media real providers** — `ffmpeg`/`ffprobe` extraction/mux are real, but
      ASR/translation/dubbing default to **MOCK**; real Whisper.cpp/LLM providers
      exist behind the opt-in `real-media-image` profile, no real dubbing/TTS
      provider exists yet
- [ ] **Vision-security** — real OCR/CV runs host-only on `:8094`; needs a
      physical webcam and is never deployed to `k8s/base`
- [ ] **CI as a real gate** — workflows exist but do not block merges until
      Actions are enabled and branch protection is configured in the GitHub UI
- [ ] **Two-k8s-tree consolidation** — `k8s/` (frozen legacy) and `infra/k8s/`
      (canonical) still coexist; converge on one source of truth

---

## v0.9 — Stable MVP

Goal: an honest, demoable core that a recruiter/contributor can run and trust.
Tagged as `v0.9.0-rc.1`.

- [ ] Green, enforced CI on every PR (reactor tests + quality gate + security
      build) and documented branch protection
- [ ] Wake-word: reliable live-mic selection + Vosk RU fallback accuracy
- [ ] Voice always-listening **soak test in CI** (headless, deterministic)
- [ ] One-command Docker/Compose bring-up covering more services (not just k3s)
- [ ] Community/hygiene files complete and cross-linked (this pass)

## v1.0 — Daily-use

Goal: reliable enough to use every day on one workstation.

- [ ] Package the desktop app (jpackage / native installer) so it launches
      without a dev toolchain
- [ ] GPU runtime detection for `llm-service` / `host-model-daemon` (graceful
      CPU fallback + clear status)
- [ ] Reduce confirmation-flow latency for risk-gated voice/vision actions
- [ ] Desktop manual endpoint override with validate-on-save (audit P1-011)
- [ ] Desktop voice tab with separate STT / TTS status pills (audit P1-013)
- [ ] Raise test-coverage thresholds and enforce them in the quality gate

## v1.1 — AI + memory

Goal: deepen the intelligence layer and tighten security.

- [ ] Planner LLM-enhanced suggestions (currently returns `501` by design)
- [ ] Unify memory note-store + chunk-store so Obsidian notes surface in RAG
- [ ] Desktop token storage encrypted at rest (currently plaintext Preferences)
- [ ] Per-jti access-token revocation cache (refresh-token revocation works today)
- [ ] Multi-key JWT rotation with a `kid` claim
- [ ] Release-artifact signing (cosign) + SBOM (cdxgen) + SAST in CI
- [ ] Dependency CVE scanning in CI beyond Dependabot (e.g. trivy gating)

## v1.2 — Smart-home + media

Goal: make the "assistant" reach into the real world and real media.

- [ ] Smart-home real device wiring (Zigbee2MQTT / MQTT / Home-Assistant bridge)
      — the static catalog and mosquitto broker are already present
- [ ] Real media ASR/translation/dubbing as a supported default (not just the
      opt-in `real-media-image` profile), including a real dubbing/TTS provider
- [ ] Android pairing + E2E device sync verified on a physical phone

## Later

Larger bets, not yet scheduled to a release:

- [ ] Proactive spoken presence proven end-to-end (host + cluster loops observe
      and reason today, but the audible loop is unverified)
- [ ] Internal mTLS between services promoted from experimental slice-studies to
      the canonical release
- [ ] Pre-built Grafana dashboards promoted from partial to fully provisioned

---

## Research

Investigations that may or may not turn into shippable features:

- LLM-assisted NLP intent extraction as a primary path (today it is experimental;
  rule-based stays primary)
- Streaming STT decode to remove the memory ceiling on large uploads
- Consolidating the two Kubernetes trees onto a single canonical generator

---

## Out of scope (for the v1.x line)

These are deliberate non-goals, documented so nobody files them as bugs:

- **Multi-tenant / multi-user isolation** — Jarvis is single-user by design
- **OIDC / external identity providers** — single-user local auth only
- **Public-internet exposure / hardening profile** — intended for the host
  machine and a trusted LAN, not the open internet
- **Denial-of-service resistance against the local operator** — the runtime
  intentionally trusts the host operator
