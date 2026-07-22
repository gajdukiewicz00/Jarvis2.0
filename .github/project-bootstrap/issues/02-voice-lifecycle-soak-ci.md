---
title: "Voice always-listening lifecycle soak test in CI"
labels: ["type:test", "area:voice", "area:ci", "priority:P1", "difficulty:intermediate"]
milestone: "v0.9 Stable MVP"
---

## Context

The always-listening lifecycle has been the source of repeated regressions (the
loop "sticking" after N commands, routing regressions, recovery gaps) and has
been hardened across many commits, including a manual 50-command soak. That soak
is not yet part of CI, so a regression can only be caught by hand.

## Current behavior

- A 50-command soak exists but is run manually, not in `reactor-tests.yml`.
- Lifecycle regressions have historically slipped in and been fixed reactively.

## Expected behavior

- A deterministic, headless soak runs in CI on every PR and fails if the
  listening loop sticks, fails to recover, or leaks state across commands.

## Scope

- `apps/voice-gateway` (and/or the desktop `VoiceSession`/`WakeWordProviderManager`
  lifecycle) test harness.
- A CI job or step wired into the existing workflows.
- Must not require a mic/speakers — drive the lifecycle with mocked/injected
  frames and assertions on state transitions.

## Acceptance criteria

- [ ] A headless soak test drives >= 50 command cycles and asserts the loop
      returns to a clean listening state each time.
- [ ] It asserts recovery after an injected fault (e.g. a dropped/failed command).
- [ ] It runs in CI and is green on `main`.
- [ ] Runtime is bounded (no unbounded sleeps / flaky timeouts).

## Testing notes

- Locally: `mvn -pl apps/voice-gateway -am test`
- Keep it deterministic — prefer injected frames and explicit state assertions
  over wall-clock waits.
