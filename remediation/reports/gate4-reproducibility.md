# Gate 4 / P1 — Fresh-clone Reproducibility Remediation

**Branch:** `fix/stable-mvp-audit-remediation`
**Date:** 2026-07-22
**Node:** `den-pc` / InternalIP `10.110.0.58` · namespace `jarvis-prod` · runtime k3s
**Constraints honored:** no Maven run, no Java/Kotlin edits, no `kubectl apply` to
live prod (apply left as a documented step). Everything below is **staged, not
committed** — left for the lead.

---

## 1. Tracked the untracked onboarding path

**Root problem (verified):** the entire Docker-compose onboarding path was
untracked on this branch — `git ls-files --others --exclude-standard` listed it,
`git ls-files` did not. A fresh clone had none of it.

**Extra defect found & fixed:** `docker-compose.yml` mounts
`./infra/docker/postgres/initdb` into `/docker-entrypoint-initdb.d`, but that
script was **git-ignored** by the over-broad `.gitignore` rule `**/postgres/`
(line 95). A fresh clone would boot Postgres with **no** `jarvis_memory` DB /
pgvector extension → memory-service Flyway V2 fails. Fixed by adding an
`infra/docker/**/postgres/` negation (mirroring the existing k8s negations),
then staging the init script. Verified with `git add --dry-run`.

### Files staged (with why)

**Compose / onboarding path (the fresh-clone backend):**
| File | Why |
|------|-----|
| `docker-compose.yml` | one-command backend (postgres+rabbitmq+core services); placeholder secrets only |
| `.env.example` | committed env template; all values are `changeme_*` placeholders (real `.env` stays git-ignored) |
| `infra/docker/service.Dockerfile` | shared JRE runtime image for the module jars |
| `infra/docker/postgres/initdb/01-init-jarvis-memory.sh` | creates `jarvis_memory` + pgvector; was wrongly ignored |
| `scripts/compose/jarvis-compose.sh` | `jarvis compose` implementation (setup/up/down/status/logs/doctor) |
| `docs/one-command-startup.md` | documents the Docker-vs-host boundary |
| `jarvis` | adds the `compose` verb **and** the doctor honesty upgrades (§3) |
| `.gitignore` | un-ignore the compose postgres init script |

**Repo hygiene / cross-platform:**
| File | Why |
|------|-----|
| `.editorconfig` | per-language indent/EOL rules |
| `.gitattributes` | LF normalization + binary/model classification |

**Release / community health:**
| File | Why |
|------|-----|
| `CHANGELOG.md`, `ROADMAP.md` | honest release + roadmap docs |
| `LICENSE`, `CONTRIBUTING.md`, `CODE_OF_CONDUCT.md` | standard OSS health files |
| `.github/pull_request_template.md`, `.github/dependabot.yml`, `.github/ISSUE_TEMPLATE/*` | contribution/onboarding scaffolding |

**GitHub project-bootstrap tooling (optional — lead may drop):**
`.github/project-bootstrap/{issues/*,labels.json,milestones.json}`,
`scripts/github/bootstrap-project.sh`.

**Gate-4 deliverables (this task):**
`scripts/infra/apply-host-endpoints.sh`, `scripts/infra/host-endpoints/*.tmpl`,
`scripts/infra/host-endpoints/rendered/.gitignore`,
`remediation/reports/gate4-image-provenance.md`, this report.

### Deliberately NOT staged (with why)
- `.coverage`, `apps/wake-word-service/.coverage` — generated Python coverage
  artifacts; belong in `.gitignore`, not in git.
- `audit/**`, `remediation/reports/gate1-audio-review.md` — other tracks' audit
  deliverables, not the onboarding path.
- All `apps/**` Java/`pom.xml` working changes — **not mine**; concurrent builds
  are editing them (constraint: no Java/Kotlin edits).
- Secrets, real `.env`, `target/`, venvs, logs, local-registry data — excluded
  by policy; scanned the staged set for real credentials → none (only
  `changeme_*` placeholders).

---

## 2. Declarative host-Endpoints (no hand-patching, no hardcoded IPs)

**Problem (verified live):** host-bridge Endpoints were hand-patched and drifted.
At audit time `host-pc-control` pointed at the RFC-5737 placeholder `192.0.2.1`;
`infra/k8s/base/host-tts-daemon/host-tts-daemon.yaml` still hardcodes the stale
`10.113.0.176` in both its Endpoints and its NetworkPolicy CIDR. Current node IP
is `10.110.0.58`.

**Fix:** `scripts/infra/apply-host-endpoints.sh` — discovers the node
**InternalIP via kubectl** (`get nodes -o jsonpath …InternalIP`), then renders
templated Endpoints (+ the TTS NetworkPolicy) from
`scripts/infra/host-endpoints/*.tmpl` into `…/rendered/`. It refuses to render
any placeholder/stale/loopback IP (blocks `192.0.2.` `198.51.100.` `203.0.113.`
`10.113.` `0.0.0.0` `127.0.0.1`). Idempotent; **does not apply** by default —
prints the exact `kubectl apply` command. `--apply` is available but was not run
against prod.

Covered bridges: `host-pc-control:8084`, `vision-security-service:8094`,
`host-model-daemon:{18080,18081,18082}`, `host-tts-daemon:18090` (+ NetworkPolicy).

### Render proof (default, no-apply)
```
[ OK ] node InternalIP = 10.110.0.58  (namespace jarvis-prod)
[ OK ] rendered .../rendered/host-pc-control.endpoints.yaml  (ip=10.110.0.58)
[ OK ] rendered .../rendered/vision-security-service.endpoints.yaml  (ip=10.110.0.58)
[ OK ] rendered .../rendered/host-model-daemon.endpoints.yaml  (ip=10.110.0.58)
[ OK ] rendered .../rendered/host-tts-daemon.endpoints.yaml  (ip=10.110.0.58)
apply (declarative, idempotent):
    kubectl -n jarvis-prod apply -f .../rendered/
```
- Every rendered `subsets.addresses.ip` = `10.110.0.58`; the TTS NetworkPolicy
  CIDR = `10.110.0.58/32`. **Zero** `192.0.2.x` / `10.113.x` / unsubstituted
  tokens remain (grep-verified).
- All four rendered manifests pass `kubectl apply --dry-run=client` → `VALID`.
- Generated `rendered/*.yaml` are git-ignored (only `rendered/.gitignore` is
  tracked) so the IP-bearing output never gets committed for one machine.

**Documented apply step (operator runs, not applied here):**
```bash
scripts/infra/apply-host-endpoints.sh --apply       # or: kubectl -n jarvis-prod apply -f scripts/infra/host-endpoints/rendered/
kubectl -n jarvis-prod rollout restart deployment/voice-gateway   # re-probe Piper TTS
```

---

## 3. `./jarvis doctor` truthfulness

A `doctor` subcommand already existed; it was **shallow** (checked only
`host-model-daemon` for the placeholder, no local-only-image check, and the
gateway check could not tell 401 from unreachable). Upgraded it (bash only — no
Java touched):

- **HTTP honesty (`probe_http`)** — classifies `ready` (200) /
  `unauthorized` (401/403) / `reachable` (other) / `unreachable` (000). The
  gateway check now reports a **401/403 as `ERROR … NOT healthy`**, never OK.
  Proven live: `/actuator/health` → 200 `ready`; an authed route
  (`/api/v1/memory/search`) with no token → 401 `unauthorized`.
- **Placeholder/stale endpoint sweep (`check_host_bridge_endpoints`)** — all four
  host bridges; flags `192.0.2.*`/`198.51.100.*`/`203.0.113.*` as PLACEHOLDER,
  `10.113.*` as STALE, empty as EMPTY, and any non-node IP as mismatch — each
  with the exact fix command.
- **Local-only image check (`check_local_only_images`)** — compares each running
  `localhost:5000/...` tag against the canonical `infra/k8s/overlays/prod`
  overlay; flags tags git cannot rebuild.

### Honest output (live run, exit 0 but ERRORs surfaced)
```
[ OK ] node reachable and Ready (InternalIP=10.110.0.58)
[ OK ] all pods Running
[ OK ] all deployments Ready
[ OK ] gateway /actuator/health UP (HTTP 200, status:UP)
[ERROR] endpoint host-pc-control: PLACEHOLDER 192.0.2.1 -> host bridge DEAD. Fix: scripts/infra/apply-host-endpoints.sh --apply
[ OK ] endpoint vision-security-service: 10.110.0.58 == node IP
[ OK ] endpoint host-model-daemon: 10.110.0.58 == node IP
[ OK ] endpoint host-tts-daemon: 10.110.0.58 == node IP
[ERROR] image llm-service:langfix1 is LOCAL-ONLY (overlay pins :w6) — git cannot rebuild this tag
[ERROR] image media-service:realmedia2 is LOCAL-ONLY (overlay pins :w7) — git cannot rebuild this tag
[ERROR] image orchestrator:pcfix4 is LOCAL-ONLY (overlay pins :w6) — git cannot rebuild this tag
[ERROR] image voice-gateway:voicefix13 is LOCAL-ONLY (overlay pins :w8) — git cannot rebuild this tag
```
Doctor no longer paints an unreachable/unauthorized/placeholder/unbuildable
state as healthy. (Follow-up nicety: make `doctor` exit non-zero when any ERROR
fires — currently informational, exit 0.)

---

## 4. Hotfix image provenance

Full mapping in **`remediation/reports/gate4-image-provenance.md`**. Summary:

| Live image | Module | Reproducible? | Build recipe |
|---|---|---|---|
| `voice-gateway:voicefix13` | `apps/voice-gateway` | YES (plain Jib) | `mvn -pl apps/voice-gateway -am -DskipTests -Djib.image.tag=voicefix13 jib:build` |
| `orchestrator:pcfix4` | `apps/orchestrator` | YES (plain Jib) | `mvn -pl apps/orchestrator -am -DskipTests -Djib.image.tag=pcfix4 jib:build` |
| `llm-service:langfix1` | `apps/llm-service` | YES (plain Jib) | `mvn -pl apps/llm-service -am -DskipTests -Djib.image.tag=langfix1 jib:build` |
| `media-service:realmedia2` | `apps/media-service` | ⚠ PARTIAL — flagged | `-Preal-media-image` profile, but real ffmpeg/whisper/piper binaries are git-ignored (only `.gitkeep`), and the live tag was built imperatively → recipe known, artifact unverified |

None of the four live tags is referenced by **either** overlay tree (`k8s/` and
`infra/k8s/`) — they exist only in the local registry. Root cause of the
recurring tag-drift is the **dual k8s tree** (REPRO-1). Maven was **not** run.

---

## Residual risks / follow-ups for the lead
1. **Apply the endpoints** (`--apply`) so `host-pc-control` stops pointing at
   `192.0.2.1`; also fix the stale `10.113.0.176` baked into
   `infra/k8s/base/host-tts-daemon/host-tts-daemon.yaml` (source manifest still
   hardcodes it — the render script overrides at apply time but the base file
   should be de-hardcoded to a placeholder for consistency).
2. **Rebuild the 4 hotfix images** at overlay-pinned tags (or repoint the
   canonical overlay) so `apply -k` == live, then reconcile the dual k8s trees.
3. **Pin media real-binaries** via a checksummed fetch manifest so `realmedia2`
   is fresh-clone reproducible.
4. Optionally make `jarvis doctor` exit non-zero on ERROR for CI gating.
