---
title: "GPU runtime detection for llm-service / host-model-daemon"
labels: ["type:enhancement", "area:ai", "area:infra", "priority:P2", "difficulty:advanced"]
milestone: "v1.0 Daily-use"
---

## Context

The brain is a local Qwen3-14B served by `host-model-daemon` (llama.cpp) with GPU
offload (`-ngl 99`). On a host without a compatible GPU/driver, the current setup
does not clearly detect that and degrade — it just underperforms or fails
opaquely. Daily-use needs a clear, graceful CPU fallback and honest status.

## Current behavior

- The host daemon is configured for GPU offload; there is no first-class runtime
  probe that reports GPU availability and switches to a sane CPU config.
- Failures surface as slow/blocked inference rather than a clear "no GPU, running
  on CPU (slower)" signal.

## Expected behavior

- On startup, detect GPU/driver availability and either use GPU offload or fall
  back to a documented CPU configuration, surfacing the chosen mode in health/
  status output (and the desktop AI Runtime view).

## Scope

- `infra/scripts/model-runtime/` daemon launch + `apps/llm-service` health/status
  surface.
- A detection step (probe for CUDA/driver) with a documented CPU fallback.
- No change to the confirmation/routing logic.

## Acceptance criteria

- [ ] Startup detects GPU availability and selects GPU vs CPU config accordingly.
- [ ] The active mode (GPU/CPU) is reported via `llm-service` status and visible
      in the desktop AI Runtime view.
- [ ] CPU fallback is documented, including expected performance caveats.
- [ ] No hard failure when a GPU is absent.

## Testing notes

- Verify the CPU fallback path on a GPU-less host (or by forcing the probe to
  report "no GPU").
- `mvn -pl apps/llm-service -am test` for the status-surface changes.
