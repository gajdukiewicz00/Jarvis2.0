---
title: "Reduce confirmation-flow latency for risk-gated actions"
labels: ["type:enhancement", "area:voice", "area:vision", "priority:P2", "difficulty:intermediate"]
milestone: "v1.0 Daily-use"
---

## Context

Risk=MEDIUM actions (e.g. volume/mute, PC control) go through a confirmation gate
("Shall I, sir?") before executing — the voice `VoiceConfirmationController` →
`PendingConfirmationRegistry` path, optionally combined with vision-security owner
verification. The safety behavior is correct, but the round trip is slow enough
to feel sluggish in a live demo, and the vision owner-verify step adds latency
when enabled.

## Current behavior

- Confirmation adds a noticeable delay between the spoken command and execution.
- When vision owner-verification is in the loop, latency grows further.
- No latency budget or measurement exists for the confirm → execute path.

## Expected behavior

- The confirm → execute path meets a documented latency budget, without weakening
  the safety gate (nothing risky executes without confirmation).

## Scope

- `apps/voice-gateway` confirmation path + `apps/orchestrator`
  `PendingConfirmationRegistry` timing.
- Optional `vision-security-service` owner-verify latency, when in the loop.
- Measurement/instrumentation to establish the budget.

## Acceptance criteria

- [ ] A latency budget for confirm → execute is defined and documented.
- [ ] Measured latency meets the budget for the voice-only confirmation path.
- [ ] The safety gate is unchanged: risky actions still require confirmation and
      still time out safely when unconfirmed.
- [ ] A test asserts the confirmation gate is not bypassed by the optimization.

## Testing notes

- `mvn -pl apps/voice-gateway -am test` and `mvn -pl apps/orchestrator -am test`.
- The confirmation gate holding on timeout is already a documented safety
  behavior — do not regress it while optimizing.
