---
title: "Docker one-command bring-up covering more services"
labels: ["type:enhancement", "area:infra", "priority:P1", "difficulty:intermediate"]
milestone: "v0.9 Stable MVP"
---

## Context

The canonical runtime is k3s (`infra/k8s/overlays/prod`), which is the right
production target but a heavy ask for a contributor who just wants to run one or
two services locally. The Spring services are Jib-built images, so a lighter
Docker/Compose path is feasible and would lower the barrier to contribution.

## Current behavior

- Full stack assumes k3s + GPU host daemon + observability.
- Only the Python sidecars ship container manifests (as `Containerfile`s); there
  is no one-command Docker/Compose bring-up for a useful subset of the backend.

## Expected behavior

- A documented one-command path (e.g. `docker compose up` or a script) that
  starts a coherent subset — at minimum Postgres + api-gateway + security-service
  + one downstream service — so a contributor can log in and hit an endpoint
  without k3s or a GPU.

## Scope

- A Compose file (or wrapper script) plus docs under `docs/` and `CONTRIBUTING.md`.
- Use the existing Jib images / build; do not introduce a second image-build path
  that can drift from the canonical one.
- Do not touch the frozen `k8s/` tree.

## Acceptance criteria

- [ ] One documented command brings up Postgres + gateway + security-service +
      one downstream service.
- [ ] A contributor can authenticate (`test1111` / `test1111`) and call at least
      one real endpoint against the Compose stack.
- [ ] Documented in `CONTRIBUTING.md` and a `docs/` page.
- [ ] It reuses the canonical image build (no divergent Dockerfiles that drift).

## Testing notes

- Verify against a clean checkout with only Docker/Podman + a JDK 21 build.
- Keep GPU/voice/vision optional — they are hardware-gated and out of scope here.
