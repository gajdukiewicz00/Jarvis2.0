# UI/UX Overhaul — progress checkpoint

Branch `feat/complete-ui-ux-overhaul` (baseline `a3ac2e8`). Full desktop suite: **1417 tests, 0 failures** at every checkpoint.

## Wave status
- [x] **Design-system foundation** — `jarvis-design.css` (calm dark, single accent, semantic tokens, no HUD glow), wired app-wide in `DesktopShellHost`. Restyles the shared `shell-*` component classes → coherent across every screen using them.
- [x] **Control Center** — real structural pass (calm header, unified accents, no emoji, misleading hardcoded-READY grid → honest Diagnostics pointer).
- [x] **Wave 0.1 — PcControlTab FX-thread freeze FIXED** (commit `9c0d444`): all blocking work (6 subprocess probes, per-action `waitFor`, blocking HTTP) → bounded executor; disposal/cancellation; per-action loading+timeout+retry. New `PcControlFxThreadWatchdogE2eTest` proves the FX thread stays responsive under a stalled backend + discards stale results.
- [x] **Wave 1 — feature-view coherence VERIFIED** (3 independent agent audits): all 13 remaining snapshot feature views (Memory, Planner, Finance, Analytics, Insights, AI, Proactive, SecuritySessions, SmartHome, AgentSwarm, MediaJobs, Settings, PcControl) were **already on the design system** — shared `shell-*` classes, honest status (pills start muted; success tone only after a real probe; MOCK/EXPERIMENTAL never green). Only 1 decorative emoji removed (Planner `↻`). Details in `ui-ux/wave1-migration.md`.
- [x] Real before/after gallery — all 14 feature views rendered: `ui-ux/baseline/screenshots/` vs `ui-ux/after/screenshots/`.

## Verified reality after this session
The 14 **feature views are visually coherent** (one design system, honest status) — confirmed by 3 agent audits + real renders. The remaining visible drift is concentrated in the **3 LIVE legacy tabs** the routes still embed:
| Tab (route) | emoji | inline styles |
|---|---:|---:|
| VoiceTab (Assistant▸Voice) | 21 | 31 |
| DevicesTab (Automation▸Smart Home) | 6 | 13 |
| PcControlTab (Automation▸PC Control) | 36→(freeze-rewritten) | ~5 |

Plus **4 dead/unmounted tabs** (HomeTab, LifeTab, AnalyticsTab, SettingsTab — not referenced by any route) to be deleted.

## RESUME CHECKPOINT (exact next actions)
1. **Migrate the 3 live legacy tabs** — start `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/ui/tabs/VoiceTab.kt`: strip 21 emoji + 31 inline styles → `shell-*` classes; then `DevicesTab.kt`, then confirm `PcControlTab.kt` emoji (freeze rewrite) — render each before/after.
2. **Delete** the 4 dead tabs after confirming no references (`grep -rn HomeTab|LifeTab|AnalyticsTab|SettingsTab` outside tests).
3. Then the deeper waves (NOT started): Wave 2 grouped-IA nav shell; Wave 3 Ctrl+K command palette; Wave 4 deep per-screen redesign (Home dashboard, Voice lifecycle, Chat streaming/tool cards); Wave 5 full state matrix; Wave 6 a11y+keyboard map; Wave 7 responsive 6-res + 125/150/200%; Wave 8 i18n RU/PL/EN extraction; Wave 9 demo + first-run; Wave 10 visual-regression-in-CI; Wave 11 perf budgets. Also: StatusAggregator 401-as-healthy honesty fix.

## Render command
`mvn -pl apps/desktop-javafx -o -Dtest=ScreenSnapshotTest -Djarvis.snapshot.dir=<dir> -Djarvis.snapshot.design=on -Dsurefire.failIfNoSpecifiedTests=false test`

## Definition of Done: NOT met. Done so far: design system + Control Center + PC-control freeze blocker + all 14 feature views coherent (verified). Remaining: 3 legacy tabs + dead-tab removal + Waves 2–13.
