---
title: "Wake-word: reliably select a live microphone (and improve Vosk RU fallback accuracy)"
labels: ["type:bug", "area:wake-word", "area:voice", "priority:P1", "difficulty:intermediate"]
milestone: "v0.9 Stable MVP"
---

## Context

The openWakeWord sidecar (`apps/wake-word-service/openwakeword_server.py`) now
provides "Always Listening" without a Picovoice key, and it already RMS-verifies
input devices to skip dead mics. But device selection across different hosts is
still the weakest link in the live voice demo: the sidecar can latch onto the
wrong input, or onto a device that reports channels but produces silence. The
Vosk fallback path (used when openWakeWord confidence is low, and for RU) also
needs an accuracy pass.

## Current behavior

- Device selection RMS-checks candidates but can still pick a non-working input
  on some hosts; there is no persistent "known-good device" hint.
- Real wake-word detection requires a live mic, so this is only exercised
  manually; the headless test suite mocks/skips the hardware path.
- Vosk RU fallback fires but its accuracy on the wake phrase has not been
  measured/tuned.

## Expected behavior

- The sidecar deterministically selects a working capture device (or clearly
  reports that none is usable), and can be pinned via an env var.
- A `/self-test` result clearly distinguishes "no device", "silent device", and
  "device OK".
- Vosk RU fallback accuracy on the wake phrase is measured and documented.

## Scope

- `apps/wake-word-service/` device-selection + `/self-test` logic.
- Env var for a preferred device index/name.
- No desktop or backend service changes required beyond wiring the env var.

## Acceptance criteria

- [ ] A preferred-device env var is honored and documented in the sidecar README/header.
- [ ] `/self-test` returns a distinct status for no-device / silent-device / OK.
- [ ] Device-selection logic has headless unit tests (fake streams) proving the
      silent-device rejection.
- [ ] Vosk RU fallback wake-phrase accuracy is measured and written down.

## Testing notes

- Headless: `.venv-wakeword/bin/python -m pytest apps/wake-word-service/`
- Live verification needs a real microphone and is operator-run; keep every new
  test hardware-independent (mock/skip), matching the existing suite's pattern.
