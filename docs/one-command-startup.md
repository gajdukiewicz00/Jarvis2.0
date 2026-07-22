# One-command backend startup (Docker Compose)

This is the **container path** for running the Jarvis 2.0 backend from a fresh
clone, with **no Kubernetes required**. It is intentionally separate from — and
does not touch — the existing k3s production flow (`./jarvis up | status |
doctor | drift-check`).

> **The honest boundary:** the **backend runs in Docker Compose**; the **JavaFX
> desktop, host audio, and PC-control run on the HOST**. See
> [Docker vs host](#what-runs-where-docker-vs-host) below. The desktop is a
> native windowed app and **cannot** run inside a headless container.

---

## TL;DR

```bash
# 1. one-time setup (creates .env from the template, checks docker)
./jarvis compose setup

# 2. infra only (Postgres + RabbitMQ) — fastest way to prove it works
./jarvis compose up infra

# 3. or the core backend (api-gateway + orchestrator + memory + planner)
./jarvis compose up core

# inspect / tear down
./jarvis compose status
./jarvis compose logs memory-service
./jarvis compose down            # stops containers; keeps DB/broker volumes
```

Equivalent raw compose commands (the launcher just wraps these):

```bash
cp .env.example .env
docker compose --profile infra up -d
docker compose --profile core  up -d   # requires the module jars + buildx>=0.17
```

The launcher/helper is the recommended path because it **builds the module jars
and images for you** with plain `docker build` (so it works even where the
`docker compose --build` buildx requirement is not met).

---

## Two launch paths (this repo keeps both)

| Path | Command | Runtime | Use it when |
|------|---------|---------|-------------|
| **Compose (new)** | `./jarvis compose up core` | Docker Compose | Fresh clone, local dev, demo, CI. No cluster. |
| **k3s (existing)** | `./jarvis up` | k3s (`jarvis-prod`) | The full production stack on a provisioned node. |

The k3s commands are unchanged. `./jarvis compose <sub>` is an additive
subcommand that delegates to `scripts/compose/jarvis-compose.sh`.

---

## Profiles

| Profile | Brings up | Needs |
|---------|-----------|-------|
| `infra` | `postgres` (pgvector) + `rabbitmq` | nothing but Docker |
| `core`  | `api-gateway`, `orchestrator`, `memory-service`, `planner-service` (+ infra) | the module jars (built on demand) |
| `ai`    | `llm-service` (+ infra) | **a model backend / GPU** — see below |
| `demo`  | core stack + a labelled synthetic-data seed (`demo-seed`) | placeholder creds only, no secrets |

Infra services carry every profile, so `core` / `ai` / `demo` automatically pull
Postgres + RabbitMQ; `infra` on its own starts only those two.

### Why `pgvector/pgvector:pg16` and not plain `postgres:16`

`memory-service` runs Flyway migrations that `CREATE EXTENSION vector` and store
`vector(384)` embeddings. Plain `postgres:16` fails migration `V2`. The compose
Postgres therefore uses `pgvector/pgvector:pg16` (the same image as
`k8s/overlays/prod/postgres-pgvector.yaml`), and
`infra/docker/postgres/initdb/01-init-jarvis-memory.sh` creates the
`jarvis_memory` database + enables the extension on first init — mirroring the
production init scripts.

### The `ai` profile is honestly marked "not self-healthy"

`llm-service` proxies to an external model daemon (an OpenAI-compatible endpoint
/ `host-model-daemon`). It will start, but it is **only healthy when a model
backend is reachable** at `LLM_MODEL_ENDPOINT`. There is **no GPU or model
bundled** here. Do not expect the `ai` profile to be green without providing one.

---

## What runs where (Docker vs host)

```
┌─────────────────────────── Docker Compose (this file) ───────────────────────────┐
│  postgres (pgvector)   rabbitmq                                                    │
│  api-gateway  orchestrator  memory-service  planner-service      [core]           │
│  llm-service (optional, needs a model backend)                   [ai]             │
└───────────────────────────────────────────────────────────────────────────────────┘
                                   ▲  HTTP / AMQP on the jarvis-net bridge
                                   │
┌──────────────────────────────── HOST (NOT in a container) ───────────────────────┐
│  desktop-javafx   → needs an X11/Wayland DISPLAY (a real windowed app)            │
│  host audio (TTS/STT, mic, speakers) → needs the host sound stack                 │
│  pc-control / vision  → needs host input, screen, and webcam access               │
└───────────────────────────────────────────────────────────────────────────────────┘
```

**The JavaFX desktop cannot run in this compose stack.** It is a native GUI that
requires a graphical display and talks to host audio and OS automation. Run it on
the host, pointed at the compose backend:

```bash
./jarvis desktop        # = mvn -pl apps/desktop-javafx -am javafx:run  (needs a DISPLAY)
```

`pc-control`, wake-word, and vision similarly need host hardware (input devices,
webcam, sound) and are **not** part of the compose core. The compose stack gives
you the reliable, hardware-free **brain + data plane**; the host provides the
**eyes, ears, mouth, and hands**.

---

## `./jarvis compose` subcommands

| Command | Does |
|---------|------|
| `setup` | Copies `.env.example` → `.env` if absent; validates docker + compose. |
| `up [profile]` | Builds jars+images as needed, `compose up -d`, waits for health. Default `core`. |
| `down [--volumes]` | Stops + removes containers. **Volumes are preserved** unless `--volumes`. |
| `status` | `compose ps` + a per-container health summary. |
| `logs <svc> [n]` | Tails `n` (default 120) log lines of a service. |
| `doctor` | Checks docker/compose/buildx, `.env`, config, loopback ports, jars, container health. |

---

## Configuration (`.env`)

`docker-compose.yml` reads `.env` automatically. Copy the template and edit the
`changeme_*` placeholders before any real use:

```bash
cp .env.example .env
```

`.env` is git-ignored; `.env.example` is the committed template and contains
**only safe placeholders — never real secrets**. Key groups:

- **Postgres** — `POSTGRES_USER/PASSWORD/DB`, `POSTGRES_PORT` (loopback bind).
- **RabbitMQ** — `RABBITMQ_DEFAULT_USER/PASS/VHOST`, `RABBITMQ_PORT`, `RABBITMQ_MGMT_PORT`.
- **Security** — `JWT_SECRET`, `SERVICE_JWT_SECRET` (≥ 32 bytes; every service
  that depends on `jarvis-common` requires one).
- **Ports** — `JARVIS_API_GATEWAY_PORT` (8080), `JARVIS_ORCHESTRATOR_PORT`
  (8083), `JARVIS_PLANNER_PORT` (8092), `JARVIS_MEMORY_SERVICE_PORT` (8093).
- **Feature flags** — kept off so the core profile is self-contained:
  `MEMORY_STARTUP_FAIL_FAST=false`, `JARVIS_MEMORY_EMBEDDING_ENABLED=false`,
  `JARVIS_MEMORY_CV_ENABLED=false`, `JARVIS_OBSIDIAN_ENABLED=false`,
  `SPRING_KAFKA_LISTENER_AUTO_STARTUP=false`, `JARVIS_LLM_ENABLED=false`.

### Ports are loopback-only

Every published port binds to `127.0.0.1` (e.g. `127.0.0.1:5432:5432`), so
Postgres, RabbitMQ, and the services are reachable from the host but **not
exposed on `0.0.0.0`**. Services find each other by name on the `jarvis-net`
bridge (`postgres`, `rabbitmq`, `orchestrator`, …).

---

## Health model (why memory-service uses the readiness probe)

Container healthchecks hit the Spring Actuator **readiness** probe
(`/actuator/health/readiness`), which reflects real serving readiness.

`memory-service` registers an `embeddingService` health indicator that reports
`DOWN` when the (optional) embedding service is absent — which pulls the
**aggregate** `/actuator/health` to `DOWN` (HTTP 503) even though the service is
fully able to serve. That is expected in the core profile (embedding is off).
`planner-service`, `orchestrator`, and `api-gateway` have no such optional
dependency, so their aggregate `/actuator/health` is `UP`.

```bash
curl http://127.0.0.1:8092/actuator/health            # planner  -> {"status":"UP",...}
curl http://127.0.0.1:8083/actuator/health            # orchestr -> {"status":"UP",...}
curl http://127.0.0.1:8080/actuator/health            # gateway  -> {"status":"UP",...}
curl http://127.0.0.1:8093/actuator/health/readiness  # memory   -> {"status":"UP"}
```

---

## Operational notes

- **Graceful shutdown:** `stop_grace_period: 35s` on each service is greater than
  Spring's `lifecycle.timeout-per-shutdown-phase` (30s), so in-flight work drains.
- **Restart policy:** `restart: unless-stopped` on long-running services;
  `restart: no` on the one-shot `demo-seed`.
- **Resource limits:** each service has `deploy.resources.limits` (CPU + memory);
  the JVM uses `-XX:MaxRAMPercentage=75` so heap tracks the container limit.
- **buildx note:** `docker compose --build` needs buildx ≥ 0.17. If yours is
  older, use `./jarvis compose up …` — it builds images with plain `docker build`
  against the shared `infra/docker/service.Dockerfile`, then `compose up -d`.
- **Data safety:** `down` keeps the `jarvis-pgdata` and `jarvis-rabbitmq` named
  volumes. Use `./jarvis compose down --volumes` to wipe them.
