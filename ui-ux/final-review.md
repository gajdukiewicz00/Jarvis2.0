# UI/UX Overhaul — Phase 1 report (foundation + first vertical slice)

Branch `feat/complete-ui-ux-overhaul` (from `a3ac2e8`). Commits `23aaa68` (design system + Control Center), `9bd050e` (audit + screenshots).

## HONEST scope statement
The brief is a full 26-phase premium overhaul of the entire ~27-screen JavaFX app (new IA/nav, command palette, per-screen redesigns + all states, accessibility, i18n, demo mode, responsive at 6 resolutions, TestFX visual-regression). That is a multi-session product. **This is NOT that.** The 32-point Definition of Done is **NOT met.** What is delivered is a real, verified foundation + one flagship screen genuinely transformed, with real rendered evidence — no faked completion.

## Delivered (real, evidence-backed)
1. **Baseline UX audit** (code-grounded): `ui-ux/screen-inventory.md` (27 real screens + 8 dead files), `ui-ux/usability-findings.md` (ranked, file:line — incl. 2 BLOCKERs), `ui-ux/information-architecture.md` (current flat 25-route list → grouped task-first IA). Design-system justification quantified: 34 hex colors, ~9 button variants, ~17 font sizes, ~96 emoji-as-icons.
2. **Design-system foundation** — `css/jarvis-design.css`: calm professional dark theme (neutral palette, single restrained accent `#6E8BFF`, semantic status tokens, 8pt rhythm, hairline depth, NO HUD glow). Redefines the shared `shell-*` classes (cards, ONE button system, status pills, inputs, tables, scrollbars, focus ring). **Wired app-wide** in `DesktopShellHost` (loaded last). Documented in `ui-ux/design-system.md`.
3. **Control Center — genuine structural pass** (not a re-skin): HUD title + "cinematic" copy → calm honest header; per-module RANDOM accent dots/borders/buttons → shared design-system classes (maturity badge = the only status color); emoji section icons removed; and the **misleading static 8× hardcoded-READY "System Status" grid (BLOCKER, unbacked by any probe) → replaced with an honest pointer to the LIVE Diagnostics screen.** Live 14B-Brain card kept.
4. **Real screenshot pipeline + before/after** — `ScreenSnapshotTest` renders all 14 feature views to real PNGs (Monocle). `ui-ux/baseline/screenshots/` (before) vs `ui-ux/after/screenshots/` (after, design applied). The render loop already caught + fixed a real bug (white TextArea on dark → `.text-area .content` token).
5. **No regression**: full desktop suite **1415 tests, 0 failures** with the changes.

## NOT done (the bulk — staged, honestly)
- **13 of 14 feature views** still use inline styles — the design system restyles their *shared* components but their bespoke inline colors/structure need the same per-screen pass Control Center got. (The re-theme alone is marginal on inline-styled screens — proven by the before/after of those screens.)
- **BLOCKER not fixed**: `PcControlTab.kt:242` blocks the JavaFX thread ~10–20 s (freeze) — legacy embedded tab, out of this slice.
- Not started: unified nav/IA implementation, command palette (Ctrl+K), Voice-lifecycle redesign, Assistant chat, deep Planner/Finance/Memory redesigns, full state matrix per screen, accessibility deep pass + keyboard map, responsive testing at 1024–2560 + 125/150%, i18n string extraction (mixed RU/EN copy remains), demo mode, TestFX visual-regression baselines, dead-screen removal (8 files).

## Next-session entry (ordered)
1. Fix the 2 BLOCKERs (PcControlTab FX-thread freeze; audit any remaining hardcoded-READY). 2. Convert the next feature views to design-system classes (Voice, Planner, Finance, Diagnostics, Settings) — one vertical slice each with before/after PNGs. 3. Then IA/nav + command palette + states + a11y + responsive + i18n + demo + visual-regression.

## Verify
```bash
git checkout feat/complete-ui-ux-overhaul
mvn -pl apps/desktop-javafx -o -Dspotless.check.skip=true test          # 1415, 0 failures
# re-render before/after:
mvn -pl apps/desktop-javafx -o -Dtest=ScreenSnapshotTest -Djarvis.snapshot.dir=$PWD/ui-ux/after/screenshots -Djarvis.snapshot.design=on -Dsurefire.failIfNoSpecifiedTests=false test
# open ui-ux/baseline/screenshots vs ui-ux/after/screenshots
```
