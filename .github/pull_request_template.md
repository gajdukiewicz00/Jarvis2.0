<!--
Thanks for contributing to Jarvis 2.0!
Keep this project HONEST about maturity — never mark something READY you haven't
exercised end-to-end. Fill in every section that applies; delete the ones that
genuinely don't.
-->

## Summary

<!-- What does this PR do, and why? One or two paragraphs. -->

## Linked issue

<!-- e.g. "Closes #123". Non-trivial work should reference a tracked issue. -->

Closes #

## Type of change

<!-- Check all that apply. -->

- [ ] 🐛 Bug fix (non-breaking change that fixes an issue)
- [ ] ✨ Feature (non-breaking change that adds capability)
- [ ] ♻️ Refactor (no behavior change)
- [ ] ⚡ Performance
- [ ] 📝 Documentation
- [ ] 🧪 Test-only change
- [ ] 🔧 Chore / build / CI / infra
- [ ] 🔐 Security fix
- [ ] 💥 Breaking change (requires a note in CHANGELOG and possibly a migration)

## Affected area(s)

<!-- e.g. voice, wake-word, desktop, ai, memory, planner, finance, media,
     security, android, infra, vision, smart-home, agent, sync, observability, ci, docs -->

## Test evidence

<!--
How did you verify this? Paste the relevant output.
  - Java module:   mvn -pl apps/<module> -am test
  - Whole reactor: mvn -B -ntp -fae test
  - Wake-word:     .venv-wakeword/bin/python -m pytest apps/wake-word-service/
Describe any manual verification (host runtime, cluster, desktop).
-->

```text
# paste mvn / pytest output or describe manual verification here
```

## Maturity impact

<!--
Does this move a feature between maturity badges (MOCK DATA / BETA / READY /
EXPERIMENTAL / UNAVAILABLE)? If so, say which and update the README matrix +
docs/STATUS.md + the desktop FeatureMaturityRegistry to match.
Only claim READY if you exercised it end-to-end against real services.
-->

- [ ] No maturity change
- [ ] Maturity changed (explain, and updated the matrix + docs to match)

## Screenshots / recordings

<!-- For desktop/UI changes. If it could only be verified headlessly, say so. -->

## Security & privacy impact

<!--
Does this touch auth, JWT/service tokens, user data, file/IO, external calls,
secrets, or the Android capture/privacy defaults?
Confirm: no hardcoded secrets, input validated at boundaries, nothing sensitive
logged. If it changes the security posture, describe it and consider a
security-focused review.
-->

- [ ] No security/privacy impact
- [ ] Has security/privacy impact (described above)

## Documentation

- [ ] Updated `README.md` / `docs/STATUS.md` / `docs/CAPABILITIES.md` /
      `docs/COMPONENT_STATUS.md` where behavior changed
- [ ] Added a `CHANGELOG.md` entry under `## [Unreleased]`
- [ ] Documented any new env var / feature flag / script
- [ ] N/A

## Checklist

- [ ] I branched off `main` and this PR targets `main`.
- [ ] Commits follow Conventional Commits (`type(scope): summary`).
- [ ] The change is focused (one logical change).
- [ ] Tests were added/updated for new behavior, and existing tests pass.
- [ ] Hardware-dependent tests are guarded so they skip cleanly in CI.
- [ ] CI (reactor tests + quality gate + security build) is green.
- [ ] I did not edit the frozen `k8s/` tree (canonical is `infra/k8s/`).
- [ ] No secrets, tokens, or credentials are committed.
