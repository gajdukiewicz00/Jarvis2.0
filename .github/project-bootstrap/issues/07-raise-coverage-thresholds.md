---
title: "Raise and enforce test-coverage thresholds in the quality gate"
labels: ["type:test", "area:ci", "priority:P2", "difficulty:intermediate"]
milestone: "v1.0 Daily-use"
---

## Context

CI already runs the full reactor test suite (`reactor-tests.yml`) and a quality
gate (`quality.yml`), but coverage is not enforced as a gating threshold. As the
codebase stabilizes toward daily-use, coverage should be measured and ratcheted
upward so regressions in tested-ness are caught automatically.

## Current behavior

- Tests run in CI, but there is no enforced minimum coverage that fails a PR.
- Coverage is uneven across the 23 modules.

## Expected behavior

- Coverage is measured per module and enforced at a documented minimum in the
  quality gate, with a plan to ratchet it up over time.

## Scope

- Coverage tooling wiring (e.g. JaCoCo) into the Maven build + `quality.yml`.
- A baseline threshold that reflects current reality, then a ratchet policy.
- Should not require rewriting large swaths of code to pass on day one.

## Acceptance criteria

- [ ] Per-module coverage is produced by the build.
- [ ] The quality gate fails a PR that drops below the configured threshold.
- [ ] The initial threshold is set to a realistic baseline and documented.
- [ ] A ratchet policy (how/when the threshold rises) is written down.

## Testing notes

- `mvn -B -ntp -fae test` produces coverage locally once wired.
- Start with a baseline that current `main` already passes, then raise it in
  follow-ups — do not merge a gate that is red on day one.
