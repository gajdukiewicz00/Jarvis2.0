# Sprint 3 (FINAL product-completion) — 6 areas

Branch `feat/complete-ui-ux-overhaul`, baseline SHA `bb4f9e5`. All six required before the final report.

## Areas
1. **Final navigation** — EXACTLY 9 primary destinations (Home/Assistant/Planner/Finance/Memory/Automation/Security/Diagnostics/Settings), expandable children, active parent+child, keyboard, palette same registry, legacy redirects, no functionality lost. — lead.
2. **Complete Assistant Chat** — history drawer, new/rename/delete/search, streaming/stop/retry/regenerate/copy/edit-resend, tool cards, source cards, code blocks, states, tests, screenshots. — agent (features/brain).
3. **RU/PL/EN localization** — ResourceBundle, extract strings, persisted + runtime switch, localized dates/times/decimals/currency/plurals/validation/errors/a11y/palette, long-string tests, per-language screenshots. — infra lead + per-feature agents.
4. **First-run wizard + Demo Mode** — 14-step wizard (real tests, no fake success) + ONE authoritative DemoMode service (badge, deterministic synthetic data, no personal data, dangerous actions simulated, reset/exit). — agents.
5. **One icon system** — licensed JavaFX-compatible family, NO proprietary font files, reusable Icon factory, replace ALL emoji/Unicode icons (active-UI emoji = 0), audit report. — lead factory + per-feature agents.
6. **Visual-regression CI + final real-desktop review** — deterministic (locale/clock/theme/demo/fonts) baseline/candidate/diff, HTML report, coverage matrix; real-desktop walkthrough. — lead.

## Final reviews (4): Product Designer, JavaFX Engineer, Accessibility, Localization. Fix all BLOCKER/HIGH/MEDIUM.

## Gate (13): suite green · exactly 9 primary · Chat scenarios · RU/PL/EN screenshots · first-run · Demo no personal data · active-UI emoji=0 · one icon family · visual-regression CI · native smoke run/NOT-RUN · a11y review clean · l10n review clean · Product+JavaFX review clean.

## Hard constraints
- Do NOT reopen Home/Planner/Finance/Logs/scroll-memory/auto-reveal/a11y infra except regressions.
- Keep the test1111 account but separate IDENTITY from PRODUCT MODE (DemoMode service; no scattered `username=="test1111"`).
- No proprietary font files committed; no emoji in active UI; one icon family.
- Suite runs FOREGROUND (`timeout 590 mvn -pl apps/desktop-javafx -o -Dspotless.check.skip=true test`); snapshot tests @EnabledIfSystemProperty-gated, run each in a FRESH fork (`-DreuseForks=false`).

## Status
- [ ] 1 nav 9-dest · [ ] 2 chat · [ ] 3 l10n · [ ] 4 first-run+demo · [ ] 5 icons · [ ] 6 visual-CI+walkthrough · [ ] final reviews
