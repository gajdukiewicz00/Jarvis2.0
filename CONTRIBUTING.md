# Contributing to Jarvis 2.0

Thanks for your interest in Jarvis 2.0 — a local-first, single-user personal AI
assistant (Java 21 / Spring Boot microservices on k3s, a JavaFX desktop shell, a
real Vosk STT + Piper TTS voice loop, a local Qwen3-14B brain, and pgvector
semantic memory).

This project values **honesty about maturity over aspirational claims**. When you
add or change something, keep the docs (`README.md`, `docs/STATUS.md`,
`docs/CAPABILITIES.md`, `docs/COMPONENT_STATUS.md`, and the desktop
`FeatureMaturityRegistry`) truthful about what actually works.

Before you start, please also read:

- [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md) — how we work together.
- [SECURITY.md](SECURITY.md) — how to report vulnerabilities (do **not** open a
  public issue for a security bug).
- [ROADMAP.md](ROADMAP.md) — where the project is going, by version.
- [AGENTS.md](AGENTS.md) and [ARCHITECTURE.md](ARCHITECTURE.md) — how the system
  is put together.

---

## Table of contents

- [Development environment](#development-environment)
- [Repository layout](#repository-layout)
- [Building](#building)
- [Running the tests](#running-the-tests)
- [Branching model](#branching-model)
- [Commit style](#commit-style)
- [Pull-request process](#pull-request-process)
- [Code style](#code-style)
- [Documentation expectations](#documentation-expectations)

---

## Development environment

You do **not** need the full k3s cluster, a GPU, a microphone, or a phone to
contribute to most of the codebase. Pick the toolchain for the area you are
touching.

### 1. Java backend (most services) — required for almost everything

- **JDK 21** (the reactor targets `<java.version>21</java.version>`). Verify with
  `java -version` — the major version must be `21`.
- **Maven 3.9+** (a repo-managed wrapper is not committed; use a system Maven).
- The 23-module Maven reactor lives under `libs/` and `apps/`; the root
  `pom.xml` is the source of truth for the module list.

```bash
java -version         # expect: openjdk version "21..."
mvn -version          # expect: Apache Maven 3.9+
```

### 2. Python wake-word sidecar — only if you touch wake-word / always-listening

The openWakeWord sidecar (`apps/wake-word-service/`) is a small FastAPI service
that runs outside the Maven reactor. It has its own virtualenv,
`.venv-wakeword/`, created from the pinned `requirements-wakeword.txt`.

```bash
python3 -m venv .venv-wakeword
.venv-wakeword/bin/pip install -r apps/wake-word-service/requirements-wakeword.txt
```

The pinned versions in `requirements-wakeword.txt` are known-good on the
reference host; install failures there are treated as fatal. Real wake-word
*detection* needs a live microphone, but the test suite is headless-safe (it
mocks or skips anything that would touch audio hardware — see below).

Other Python sidecars (`apps/embedding-service-py`, the deprecated
`apps/llm-server-py`) have their own requirements files and are only needed for
memory/embedding or legacy-LLM work respectively.

### 3. Docker — for running the backend without the full cluster

The Spring Boot services are packaged as container images (Jib). You can build
and run individual services with Docker/Podman rather than standing up k3s. The
canonical Kubernetes source of truth is `infra/k8s/overlays/prod`; `k8s/` is a
frozen legacy tree — do not edit it (a guard rejects such edits).

### 4. Android client — only if you touch `apps/android-app`

`apps/android-app/` is a separate Gradle project, intentionally **excluded from
the Maven reactor**. Build it with its own Gradle wrapper; it is not produced by
`mvn` and its status is beta/experimental.

---

## Repository layout

| Path | What it is |
| --- | --- |
| `libs/` | Pure-POJO shared contracts (`command-schema`, `event-schema`, `sync-protocol`). |
| `apps/*` (Spring Boot) | The deployable microservices (api-gateway, voice-gateway, orchestrator, nlp-service, pc-control, life-tracker, planner-service, memory-service, llm-service, security-service, smart-home-service, media-service, agent-service, analytics-service, user-profile, sync-service, cloud-relay, vision-security-service). |
| `apps/jarvis-common` | Shared Spring auto-configuration library. |
| `apps/desktop-javafx` | The JavaFX desktop shell + launcher (Kotlin). |
| `apps/wake-word-service` | Python openWakeWord sidecar (not in the Maven reactor). |
| `apps/embedding-service-py`, `apps/llm-server-py` | Python workers (embeddings; deprecated LLM wrapper). |
| `apps/android-app` | Gradle Android client (separate build). |
| `infra/k8s/` | **Canonical** Kubernetes manifests (`overlays/prod`). |
| `k8s/` | **Frozen** legacy Kubernetes tree — do not edit. |
| `scripts/` | Runtime, deploy, verification, and demo scripts. |
| `docs/` | Status, capabilities, architecture, ADRs, security docs. |

---

## Building

```bash
# Whole reactor, compile + package without tests (fast smoke that it all builds):
mvn -B -ntp -DskipTests package

# Build a single service and everything it depends on:
mvn -pl apps/voice-gateway -am -DskipTests package
```

`-pl <module>` selects a module, `-am` ("also make") builds its upstream
dependencies too. Prefer this over building the whole reactor when you are
iterating on one service.

---

## Running the tests

Tests are the primary signal in CI (`.github/workflows/reactor-tests.yml` runs
`mvn -B -ntp -fae test` across the whole reactor).

### Java — a single module (fastest inner loop)

```bash
mvn -pl apps/<module> -am test
# e.g.
mvn -pl apps/voice-gateway -am test
mvn -pl apps/orchestrator  -am test
```

### Java — the whole reactor (what CI runs)

```bash
mvn -B -ntp -fae test      # -fae = --fail-at-end, so you see every failure
```

### Python wake-word sidecar

```bash
.venv-wakeword/bin/python -m pytest apps/wake-word-service/
```

The suite is CI/headless-safe: hardware-touching paths are mocked with fake
streams/engines, and anything that genuinely needs a microphone is guarded so it
**skips** cleanly when no input device is present. The pure logic (device
filtering, duplicate-wake dedup, pause/resume/listening state) always runs.

### Guidance

- **Add tests for new behavior.** New services and non-trivial logic should ship
  with unit tests; API/DB-level behavior should get an integration test where
  practical.
- **Fix the implementation, not the test** — unless the test itself encodes a
  wrong expectation.
- Keep tests deterministic and hardware-independent. If a test needs a mic,
  speaker, GPU, camera, or phone, guard it so it skips in CI, following the
  pattern already used in `apps/wake-word-service/test_openwakeword_server.py`.

---

## Branching model

- `main` is **PR-protected**. Direct pushes are blocked; every change lands
  through a pull request.
- Branch off `main` using a short, descriptive prefix:

  ```
  feat/wake-word-device-selection
  fix/voice-lifecycle-soak
  docs/roadmap-refresh
  chore/dependabot-grouping
  ```

- Keep branches focused — one logical change per PR. Rebase or merge `main` in
  before requesting review so your branch is up to date.

---

## Commit style

Use **[Conventional Commits](https://www.conventionalcommits.org/)**. The
existing history follows this closely — scan `git log --oneline` for examples.

```
<type>(<optional-scope>): <short imperative summary>

<optional body explaining what and why, not how>
```

Types used in this repo: `feat`, `fix`, `refactor`, `docs`, `test`, `chore`,
`perf`, `ci`, `deploy`, `build`.

Scopes are the area you touched (`voice`, `wake`, `desktop`, `media`, `k8s`,
`ci`, …). Examples from the real history:

```
feat(wake): openWakeWord provider — Always Listening without Picovoice key
fix(voice): harden always-listening lifecycle + fix routing regressions
ci: run required workflows on every PR to main (no path filter)
```

Keep the summary under ~72 characters and in the imperative mood ("add", not
"added"). Explain non-obvious *why* in the body.

---

## Pull-request process

1. **Open a PR against `main`** using the
   [pull-request template](.github/pull_request_template.md). Fill in every
   section that applies — summary, linked issue, type of change, test evidence,
   security/privacy impact, and the checklist.
2. **Link the issue** it closes (`Closes #123`). For non-trivial work, open an
   issue first (see the [issue templates](.github/ISSUE_TEMPLATE/)) so the change
   is tracked and scoped.
3. **Make CI green.** The reactor test suite, quality gate, and security/build
   checks run on every PR. A red pipeline blocks merge.
4. **Provide test evidence.** Paste the relevant `mvn -pl … test` /
   `pytest` output, or describe how you exercised the change. If the change is
   visual (desktop UI), attach a screenshot; note honestly if it could only be
   verified headlessly.
5. **Call out honesty impact.** If your change moves a feature between maturity
   badges (e.g. `MOCK DATA → BETA`, `BETA → READY`), update the maturity matrix
   and say so in the PR. Never mark something `READY` that you have not exercised
   end-to-end.
6. **Address review.** Resolve CRITICAL/HIGH review findings before merge; fix
   MEDIUM where practical.

Security-sensitive changes (auth, JWT, service tokens, user data, file/IO,
external calls) get extra scrutiny — see the security review triggers in the
repo's review conventions.

---

## Code style

- **Java 21 / Spring Boot** conventions: constructor injection, small focused
  classes, explicit error handling, no swallowed exceptions. Keep controllers
  thin and push logic into services.
- **Kotlin** (desktop): idiomatic Kotlin; keep UI state handling explicit.
- **General:** many small, cohesive files over few large ones. Aim for functions
  under ~50 lines and files well under 800. Prefer early returns over deep
  nesting. Use named constants instead of magic numbers.
- **Immutability:** prefer returning new values over mutating shared state,
  especially in the schema/contract libraries under `libs/`.
- **Security:** never hardcode secrets. Secrets come from environment /
  Kubernetes secrets (`SERVICE_JWT_SECRET`, `JWT_SECRET`, etc.). Validate input
  at service boundaries. Don't leak sensitive data in error messages or logs
  (the codebase already redacts tokens/keys before logging — keep it that way).
- Match the style of the file you are editing; don't reformat unrelated code.

---

## Documentation expectations

Because this project promises honesty about maturity, documentation is part of
"done":

- Update `README.md` and `docs/STATUS.md` when you change what actually works.
- Update `docs/CAPABILITIES.md` / `docs/COMPONENT_STATUS.md` when a capability's
  status changes (e.g. a `🟡 partial` becomes `✅ working`, or a service moves
  runtime modes).
- Keep the desktop `FeatureMaturityRegistry` and the README maturity matrix in
  sync — the running app makes the same claims as the docs.
- Add or update a `docs/services/<service>.md` entry when you add a service or
  materially change one.
- Add an entry to [CHANGELOG.md](CHANGELOG.md) under `## [Unreleased]` for any
  user-visible change, following Keep a Changelog.
- If you add an environment variable, feature flag, or script, document it where
  a reader would look for it (service README, script header, or the relevant
  `docs/` page).

Thanks for helping keep Jarvis honest and working. 🛠️
