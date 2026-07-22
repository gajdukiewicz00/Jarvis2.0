# Gate 4 — Hotfix Image Provenance & Reproducible Build Recipes

**Branch:** `fix/stable-mvp-audit-remediation`
**Date:** 2026-07-22
**Node:** `den-pc` / InternalIP `10.110.0.58` (namespace `jarvis-prod`, k3s)

## Problem

Four live Deployments run **local-registry-only hotfix images** whose tags are
referenced by **no committed overlay**. A `kubectl apply -k` of either overlay
tree, or a fresh clone + rebuild, would replace these running images with a
*different* tag — git cannot reproduce what is actually running.

Evidence — live images (`kubectl -n jarvis-prod get deploy -o ...image`):

| Deployment      | Live image (localhost:5000)          | infra/k8s overlay pin | k8s/ overlay pin |
|-----------------|--------------------------------------|-----------------------|------------------|
| voice-gateway   | `jarvis/voice-gateway:voicefix13`    | `:w8`                 | `:movie6`        |
| media-service   | `jarvis/media-service:realmedia2`    | `:w7`                 | `:movie1`        |
| orchestrator    | `jarvis/orchestrator:pcfix4`         | `:w6`                 | `:moviepc7`      |
| llm-service     | `jarvis/llm-service:langfix1`        | `:w6`                 | `:movie9`        |

None of the four live tags appears in **either** overlay's `images:` block —
they exist only as blobs in the `localhost:5000` registry. (`llm-server:local`
is the one deploy that legitimately matches the overlay `:local` pin.)

`jarvis doctor` now surfaces this automatically (see `check_local_only_images`):

```
[ERROR] image llm-service:langfix1 is LOCAL-ONLY (overlay pins :w6) — git cannot rebuild this tag
[ERROR] image media-service:realmedia2 is LOCAL-ONLY (overlay pins :w7) — git cannot rebuild this tag
[ERROR] image orchestrator:pcfix4 is LOCAL-ONLY (overlay pins :w6) — git cannot rebuild this tag
[ERROR] image voice-gateway:voicefix13 is LOCAL-ONLY (overlay pins :w8) — git cannot rebuild this tag
```

## Build system (how these images are produced)

- Root `pom.xml` configures Jib: image =
  `${jib.image.registry}/${jib.image.namespace}/${project.artifactId}` =
  `localhost:5000/jarvis/<module>`, tags `${jib.image.tag}` (default `local`)
  and `${project.version}` (`1.0.0`). Base = `eclipse-temurin:21-jre-jammy`.
- Each module's `artifactId` equals its directory name
  (`voice-gateway`, `media-service`, `orchestrator`, `llm-service`), so the
  image short-name always matches the running image.
- Canonical builder: `infra/scripts/microk8s/build-images.sh` (Dockerless — Jib
  for Java, podman for Python), honoring `REGISTRY`, `IMAGE_NAMESPACE`,
  `IMAGE_TAG`. Per-module recipe below is the minimal reproducer.

> NOTE: Maven was intentionally **not run** for this report (other builds in
> flight). Recipes are derived from the committed pom/plugin config, not executed.

## Per-image provenance → reproducible build command

### 1. voice-gateway:voicefix13  — REPRODUCIBLE (standard Jib)
- **Module:** `apps/voice-gateway` (`artifactId: voice-gateway`), `jib.skip=false`, no custom base/extra dirs.
- **Rebuild:**
  ```bash
  mvn -pl apps/voice-gateway -am -DskipTests -Djib.image.tag=voicefix13 jib:build
  # -> pushes localhost:5000/jarvis/voice-gateway:voicefix13
  ```
- **Fix forward:** bump `infra/k8s/overlays/prod/kustomization.yaml`
  `jarvis/voice-gateway` `newTag` to the intended tag and rebuild that tag, so
  `apply -k` and the running image agree.

### 2. orchestrator:pcfix4  — REPRODUCIBLE (standard Jib)
- **Module:** `apps/orchestrator` (`artifactId: orchestrator`), standard Jib, no extras.
- **Rebuild:**
  ```bash
  mvn -pl apps/orchestrator -am -DskipTests -Djib.image.tag=pcfix4 jib:build
  # -> pushes localhost:5000/jarvis/orchestrator:pcfix4
  ```

### 3. llm-service:langfix1  — REPRODUCIBLE (standard Jib)
- **Module:** `apps/llm-service` (`artifactId: llm-service`), standard Jib, no extras.
  Runtime health additionally depends on `host-model-daemon` reachability (host bridge, Gate-4 endpoint script), but the *image* is a plain build.
- **Rebuild:**
  ```bash
  mvn -pl apps/llm-service -am -DskipTests -Djib.image.tag=langfix1 jib:build
  # -> pushes localhost:5000/jarvis/llm-service:langfix1
  ```

### 4. media-service:realmedia2  — PARTIALLY REPRODUCIBLE ⚠ (FLAGGED)
- **Module:** `apps/media-service` (`artifactId: media-service`).
- **Source identified:** the committed `-Preal-media-image` Maven profile
  (`apps/media-service/pom.xml`) bundles real `ffmpeg`/`ffprobe`/`whisper-cli`/
  `piper` binaries + a whisper GGML model + a Piper voice into the temurin base
  via Jib `extraDirectories`.
- **Reproducibility gap:** those binaries/models are **git-ignored**
  (`.gitignore:157 apps/media-service/docker/real-media-binaries/bin/*`; only
  `.gitkeep` + `README.md` are tracked). A fresh clone has empty `bin/`,
  `models/`, `voices/` dirs, so the profile build produces an image *without*
  the real media stack. The binaries currently exist only on this workstation's
  disk.
- **Rebuild (requires re-provisioning external assets first):**
  ```bash
  # 1. Re-populate apps/media-service/docker/real-media-binaries/{bin,models,voices}
  #    per apps/media-service/docker/real-media-binaries/README.md
  #    (static ffmpeg/ffprobe, whisper.cpp whisper-cli, rhasspy/piper, ggml model,
  #     a Piper .onnx + .onnx.json voice).
  # 2. Build with the opt-in profile:
  mvn -pl apps/media-service -am -DskipTests -Preal-media-image \
      clean install jib:build -Djib.image.tag=realmedia2
  # 3. Deploy env: MEDIA_FFMPEG_MODE=real MEDIA_FFPROBE_MODE=real
  #    MEDIA_ASR_MODE=whisper MEDIA_TTS_MODE=real
  #    MEDIA_ASR_BINARY=/usr/local/bin/whisper-cli
  #    MEDIA_ASR_MODEL_PATH=/opt/whisper/models/ggml-base.bin
  #    MEDIA_TTS_BINARY=/usr/local/bin/piper
  #    MEDIA_TTS_VOICE_MODEL_PATH=/opt/piper/voices/ru-neutral.onnx
  ```
- **Caveat / cannot fully verify:** per project memory, `realmedia2` was built
  **imperatively/uncommitted**. The committed `-Preal-media-image` profile is
  the documented path and should reproduce an equivalent image, but bit-for-bit
  equivalence with the live `realmedia2` is **not verified** (binary/model
  versions were not pinned in git). Treat this as "reproducible recipe,
  unverified artifact until the binaries are re-provisioned and the image is
  re-smoke-tested."

## Recommended remediation (out of scope here — no builds run)

1. Reconcile the two overlay trees (`k8s/` vs `infra/k8s/`) to a single canonical
   one (root cause REPRO-1) so a tag has exactly one source of truth.
2. Rebuild each of the 4 images at a tag that the canonical overlay pins (or
   repoint the overlay to these tags), then `apply -k` so live == git.
3. Pin the media real-binaries provenance: commit a fetch/checksum manifest
   (URLs + sha256) under `apps/media-service/docker/real-media-binaries/` so the
   assets are reproducible without committing large binaries.
