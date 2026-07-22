---
title: "Replace the remaining mock media providers (ASR / translation / dubbing)"
labels: ["type:feature", "area:media", "priority:P2", "difficulty:advanced"]
milestone: "v1.1 AI + memory"
---

## Context

`media-service` has a real, Postgres-backed async job queue and real
`ffmpeg`/`ffprobe` extraction/mux. But ASR, translation, and dubbing default to
**mock** providers (`MockAsrProvider`, `MockTranslationProvider`, a placeholder
TTS marker writer). Real `WhisperCppAsrProvider` / `LlmTranslationProvider` exist
but only behind the opt-in `real-media-image` Maven profile, and **no real
dubbing/TTS provider exists at all** yet. The README maturity matrix honestly
marks Media Jobs as `MOCK DATA` for this reason.

## Current behavior

- Default runtime: mock ASR/translation/dubbing.
- Real ASR/translation require the `real-media-image` profile + Whisper.cpp
  binaries/models.
- No real dubbing/TTS provider.

## Expected behavior

- Real ASR + translation are wired as a supported, documented path (not just an
  opt-in image), and a real dubbing/TTS provider exists — so the Media Jobs tile
  can move from `MOCK DATA` toward `BETA`/`READY`.

## Scope

- `apps/media-service` provider wiring + `media.*.mode` flags.
- A real dubbing/TTS provider (likely reusing the existing Piper TTS daemon).
- Docs: `apps/media-service/README.md`, README maturity matrix, `docs/STATUS.md`.

## Acceptance criteria

- [ ] Real ASR + translation run through a documented, supported configuration.
- [ ] A real dubbing/TTS provider produces actual audio (not a marker file).
- [ ] Provider mode (mock vs real) is visible in job output/status.
- [ ] The maturity matrix + `docs/STATUS.md` are updated to reflect the new,
      honest status.

## Testing notes

- `mvn -pl apps/media-service -am test` (80+ tests already exist).
- Real providers need the binaries/models — guard those tests so CI still passes
  without them, matching how the mock/real split is handled today.
