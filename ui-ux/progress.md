# UI/UX Overhaul — progress checkpoint

Branch `feat/complete-ui-ux-overhaul` (baseline `a3ac2e8`). Full desktop suite green at each checkpoint.

## DONE
- [x] Design-system foundation (`jarvis-design.css`, wired app-wide) + Control Center structural pass.
- [x] All 14 feature views verified coherent on the design system (3 agent audits + renders).
- [x] **Wave 0.1** PcControlTab FX-thread freeze fixed (bounded executor, disposal/cancellation, watchdog test).
- [x] **Wave 2 — live legacy tabs + nav + dead-code + scrollability:**
  - [x] **ShellNavPane** rewritten: SCROLLABLE grouped items region (fitToWidth, vbar AS_NEEDED) + FIXED footer (always reachable) + task-first grouping (Home/Assistant/Planner/Finance/Memory/Automation/Security/Diagnostics/Settings) + active-route auto-scroll-into-view. Route registry unchanged.
  - [x] **VoiceTab** restructured to BorderPane: primary controls (state, wake phrase, mic, Manual Talk/Always Listening/Stop) FIXED in top (never scroll); only transcript CENTER scrolls (follow-tail near-bottom only); diagnostics in a collapsed TitledPane. Voice pipeline untouched. `VoiceTabLayoutE2eTest` asserts the sticky guarantee.
  - [x] **DevicesTab** redesigned: emoji/inline → design system; HONEST status (mock/seed/offline never green; success only for a live-connected real device); empty + not-configured states; `SmartHomeDeviceHonestyE2eTest`.
  - [x] **PcControlTab** emoji stripped (35 → 0) on top of the freeze fix.
  - [x] **Dead tabs removed** (10 files: HomeTab/AnalyticsTab/SettingsTab/SettingsDialog + 6 orphaned tests), proven unreferenced.
  - [x] **Ctrl+K command palette**: the existing legacy palette (live-navigator-wired + top-bar button) was found working; consolidated (discarded a duplicate a parallel agent built). Confirmed present.
  - [x] Scroll/overflow architecture report (`ui-ux/scroll-overflow-report.md`): shell already had independent scroll regions (fixed top bar, page content ScrollPane); the two real gaps (nav scroll, VoiceTab sticky) are now fixed + test-verified.

## Verified: nothing important is now clipped/unreachable at small sizes
Nav scrolls with a fixed footer; VoiceTab primary controls are structurally in `BorderPane.top` (test-proven not to scroll). Page content already scrolls. Nested scroll kept minimal (virtualized tables/lists not double-wrapped; documented).

## NOT DONE (remaining waves — honest)
- Deep Home dashboard (Wave 5), deep Assistant chat streaming/tool-cards (Wave 6), Voice deep lifecycle visuals beyond the sticky restructure.
- StatusAggregator 401-as-healthy fix (Wave 7); full async state matrix (Wave 8).
- Accessibility keyboard-only walkthrough (Wave 9); responsive + HiDPI 6-resolution/4-scale matrix with screenshots (Wave 10).
- i18n RU/PL/EN ResourceBundle extraction (Wave 11); first-run + demo mode (Wave 12).
- Visual-regression in CI (Wave 13); performance budgets (Wave 14).
- Remaining dead views (LifeView/AutomationsView/DeviceStateHistoryView — recipe in wave2b doc).
- Dialog max-height/scroll at 200%, settings sticky Save footer, chat composer-fixed layout, per-route scroll memory, focus-auto-reveal in content, minor legacy-accent button drift.
- Screenshot capture of the nav/VoiceTab chrome (currently test-verified; ScreenSnapshotTest renders feature views, not the shell chrome/tabs).

## Resume checkpoint
Extend ScreenSnapshotTest to also render the shell (nav) + VoiceTab for chrome screenshots; then Wave 5 (Home dashboard) → Wave 7 (StatusAggregator honesty) → Wave 10 (responsive/HiDPI matrix) → Waves 6/8/9/11/12/13/14.

## Definition of Done: NOT met. Milestone this wave (3 live legacy tabs + dead-tab removal + grouped nav + Ctrl+K + green suite): substantially delivered.
