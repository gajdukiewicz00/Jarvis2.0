# Wave 1 — Design-System Migration Log

Mechanical migration of feature screens to the shared `css/jarvis-design.css`
design system (shell-* classes), mirroring the ControlCenterView pass.

Shared classes in scope: `shell-page-title`, `shell-page-subtitle`,
`shell-section-card`, `shell-section-title`, `shell-section-subtitle`,
`shell-action-button`, `shell-action-button-danger`, `shell-status-pill` +
`shell-status-tone-{ready,warning,error,info,muted}`, and the standard
`.text-field/.text-area/.combo-box/.table-view/.list-view` skins.

---

## PlannerView.kt
`apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/planner/PlannerView.kt`

- **Inline styles removed: 0** — the screen was already fully on the design
  system. Page title uses `shell-page-title`, subtitle `shell-page-subtitle`,
  every card `shell-section-card`, card titles `shell-section-title`, bodies
  `shell-section-subtitle`, all buttons `shell-action-button` /
  `shell-action-button-danger`, and status chips `shell-status-pill` with tone
  classes applied via the local `applyTone(...)`. No `style = "-fx-..."`, no
  `setStyle(...)`, no hardcoded hex present before or after.
- **Emojis removed: 1** — the decorative recurrence glyph in the status pill:
  `statusPill("↻ Recurring")` → `statusPill("Recurring")`. The pill already
  carries `shell-status-tone-info`, so the meaning is preserved without the icon.
- **False-READY fixed: 0** — the `feedbackPill` starts muted (`statusPill("Planner")`),
  and the only `"Ready"`/success-tone write happens inside `refreshSnapshot()`
  *after* `readModel.loadSnapshot()` and the sibling live reads succeed. It is a
  real post-probe status, not a hardcoded green; left as-is per rule 3.
- **Inline styles intentionally kept: none.** No runtime-computed colors exist in
  this file; task status colors are already expressed as tone styleClasses
  (`DONE → success`, `CANCELLED → error`, else `info`), not inline fills.

## FinanceReviewView.kt
`apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/finance/FinanceReviewView.kt`

- **Inline styles removed: 0** — already migrated. Uses `shell-page-title` /
  `shell-page-subtitle` in the header, `shell-section-card` for parser/queue/inbox
  cards, `ShellPanelSupport.sectionTitle/sectionSubtitle` (which emit
  `shell-section-title` / `shell-section-subtitle`), `shell-action-button` /
  `shell-action-button-danger` for actions, and `ShellPanelSupport.statusPill` +
  `applyTone(...)` for confidence/status chips. No inline `-fx-*`, `setStyle`, or hex.
- **Emojis removed: 0** — no decorative UI emoji. Non-ASCII present is legitimate
  data/typography only: `·` separators in card labels, `—`/`…` typographic
  punctuation, and Polish/currency sample text in the parser prompt
  (`Purchase … zł …`, `Płatność …`). All retained as data content.
- **False-READY fixed: 0** — `statusPill` starts muted (`statusPill("Review")`).
  The `"Ready"`/success-tone write in `runAction(...)` only fires after the wrapped
  backend call (`parseBatch` / `approve`) completes successfully. Confidence chips
  are honestly toned (`MEDIUM → warning`, else `error`). Live-backed; left as-is.
- **Inline styles intentionally kept: none.**

## MemoryView.kt
`apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/memory/MemoryView.kt`

- **Inline styles removed: 0** — already migrated. Header on `shell-page-title` /
  `shell-page-subtitle`; search / bulk-actions / results panels on
  `shell-section-card`; section headings via `ShellPanelSupport.sectionTitle`;
  bodies/labels via `ShellPanelSupport.sectionSubtitle` (incl. the "Import conflict
  mode:" label); all buttons `shell-action-button`; source pills via
  `ShellPanelSupport.statusPill` + `applyTone(...)`. No inline `-fx-*`, `setStyle`, or hex.
- **Emojis removed: 0** — no decorative UI emoji. Non-ASCII is legitimate: `·`
  separators, `…`/`—` typography, and Cyrillic user-facing strings (search prompt,
  "Память временно недоступна", etc.) which are localized data content, retained.
- **False-READY fixed: 0** — `statusPill` starts muted (`statusPill("Memory")`).
  Each `"Ready"`/success-tone write (search load, note-for-edit load, provenance
  load, export prepare) is set only after its backing worker call returns. Source
  chips use the neutral `shell-status-tone-info`. All live-backed; left as-is.
- **Inline styles intentionally kept: none.**

## AnalyticsView.kt
`apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/analytics/AnalyticsView.kt`

- **Inline styles removed: 0** — already migrated. Header uses `shell-page-title` /
  `shell-page-subtitle`; each chart card is a `shell-section-card`; card titles come
  from `ShellPanelSupport.sectionTitle` (`shell-section-title`); the Refresh button
  is `shell-action-button`; the page + per-chart chips are `ShellPanelSupport.statusPill`
  toned via `applyTone(...)`. No inline `-fx-*`, no `setStyle(...)`, no hardcoded hex.
- **Emojis removed: 0** — no decorative UI emoji. Non-ASCII is legitimate only:
  `…` in "Loading…" placeholders, `—` in the subtitle/docstring, and the Russian
  fallback "Временно недоступно" shown when a chart endpoint is down. All retained
  as content.
- **False-READY fixed: 0** — the status pill starts muted (`statusPill("Analytics")`),
  goes to "Loading" (`shell-status-tone-info`) during a refresh, and only writes
  "Ready"/`shell-status-tone-success` when at least one chart returns
  `Result.Available` (`anyUp`); otherwise "Unavailable"/warning. Per-chart pills read
  "OK"/success only on `Available`, "Unavailable"/warning otherwise. All post-probe.
- **Inline styles intentionally kept: none.** The view-local chart classes
  (`analytics-chart`, `analytics-chart-empty`) and the `diagnostics-code-value`
  endpoint label are styleClasses, not inline styles — backed by the retained
  `analytics-charts.css` (+ `shell.css`); the stylesheet load in `init` is left intact
  per the task note. Chart bar/pie/line logic and threading untouched.

## InsightsView.kt
`apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/insights/InsightsView.kt`

- **Inline styles removed: 0** — already migrated. Header on `shell-page-title` /
  `shell-page-subtitle`; each section is a `shell-section-card` with a
  `ShellPanelSupport.sectionTitle`; Refresh is `shell-action-button`; page + section +
  grade/severity chips are `ShellPanelSupport.statusPill` toned via `applyTone(...)`.
  No inline `-fx-*`, `setStyle`, or hex.
- **Emojis removed: 0** — no decorative UI emoji. Non-ASCII is legitimate: `·`/`—`/`…`
  typography, the `—` null-value placeholder in `scalarText`, and the Russian
  "Временно недоступно" fallback line. All retained.
- **False-READY fixed: 0** — status pill starts muted (`statusPill("Insights")`),
  "Loading"/info during refresh, then "Ready"/success only when any section is
  `Result.Available` (`anyUp`), else "Unavailable"/warning. Section pills say "OK"/success
  only on `Available`; grade/severity tones are derived from the live payload
  (A/B→success, C→warning, else error; WARN→warning, ERROR→error, else info). All post-probe.
- **Inline styles intentionally kept: none.** The gauge/score/json view-local classes
  (`insights-gauge*`, `insights-score-*`, `insights-json-*`, `insights-item-*`,
  `insights-raw-block`, etc.) are styleClasses backed by the retained
  `insights-gauges.css`; that stylesheet load in `init` is left intact per the task note.
  Gauge fractions, tone thresholds, and JSON rendering logic untouched.

## AiView.kt
`apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/ai/AiView.kt`

- **Inline styles removed: 0** — already migrated. Header on `shell-page-title` /
  `shell-page-subtitle`; overview / status / info / actions panels on
  `shell-section-card`; section headings `shell-section-title`, bodies
  `shell-section-subtitle`; Refresh/Start/Restart are `shell-action-button`, Stop is
  `shell-action-button-danger`; every pill is `shell-status-pill` toned via the local
  `applyTone(...)` / `statusPill(...)`. No inline `-fx-*`, `setStyle`, or hex.
- **Emojis removed: 0** — no decorative UI emoji anywhere in user-facing strings. The
  only non-ASCII is `—` em-dashes inside code comments. Nothing removed.
- **False-READY fixed: 0** — the overall pill starts muted (`statusPill("Checking AI")`)
  with headline "Checking AI runtime..."; every pill's text and tone are written from the
  live `readModel.refresh()` snapshot in `renderSnapshot(...)`. LLM reads "Ready" iff
  `llm.available`; GPU is single-sourced through `GpuStatus.toStatusLevel()` (pill text and
  tone can't contradict — see the in-file honesty comment); memory/embedding/lifecycle
  derive from live fields. No hardcoded green.
- **Inline styles intentionally kept: none.** The `ai-*` view-local classes
  (`ai-status-card`, `ai-overall-*`, `ai-detail-label`, `ai-code-label`, `ai-field-label`,
  `ai-form-grid`, `ai-action-grid`, `shell-ai-view`, …) are styleClasses backed by
  `shell.css`, not inline styles. Handlers/threading/lifecycle scripts untouched.

## ProactiveView.kt
`apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/proactive/ProactiveView.kt`

- **Inline styles removed: 0** — already migrated. Header on `shell-page-title` /
  `shell-page-subtitle`; the observations panel and per-observation cards are
  `shell-section-card`; titles via `ShellPanelSupport.sectionTitle`, body via
  `sectionSubtitle`; Refresh is `shell-action-button`; the status chip is
  `ShellPanelSupport.statusPill` toned via `applyTone(...)`; the empty state uses
  `shell-placeholder` / `shell-placeholder-body`. No inline `-fx-*`, `setStyle`, or hex.
- **Emojis removed: 0** — no decorative UI emoji. Non-ASCII is legitimate: `—` em-dashes
  in prose/strings and the Russian "Проактивный модуль временно недоступен" fallback.
  All retained.
- **False-READY fixed: 0** — the chip starts muted (`statusPill("Proactive")`) with a
  "Refresh to load…" placeholder; "Checking"/info during refresh; "Ready"/success is
  written only on `Result.Available`. When the host-side feed is absent (404 across all
  routes) it honestly reads "Partial feature"/warning and states it runs host-side only —
  it never claims ready when the feed isn't exposed. Genuinely-live status; left as-is.
- **Inline styles intentionally kept: none.** All classes are shared shell-* classes; no
  runtime-computed inline colors exist. Handlers/threading untouched.

---

### Summary

| File | Inline removed | Emoji removed | False-READY fixed |
|------|:--:|:--:|:--:|
| PlannerView.kt | 0 | 1 | 0 |
| FinanceReviewView.kt | 0 | 0 | 0 |
| MemoryView.kt | 0 | 0 | 0 |
| AnalyticsView.kt | 0 | 0 | 0 |
| InsightsView.kt | 0 | 0 | 0 |
| AiView.kt | 0 | 0 | 0 |
| ProactiveView.kt | 0 | 0 | 0 |

All seven screens documented here were already conformant with the shared design
system prior to this pass (no inline visual styles, no `setStyle`, no hardcoded hex).
Across the whole set the only code change applied was removing the decorative `↻`
icon from the Planner "Recurring" status pill; the Analytics / Insights / AI / Proactive
pass required no edits at all (already clean). No layout, handler, chart, API-call,
threading, or text-meaning changes were made. Files remain logically intact with no
dangling references. The `analytics-charts.css` and `insights-gauges.css` view-local
stylesheet loads were left intact per the task note.

---

## Batch — Security / SmartHome / AgentSwarm / Media / Settings / PcControl

Wave-1 pass over the six feature screens that carry mock/experimental surfaces.
All six were found already on the shared design system; the honesty audit
(rule 3) confirmed no mock/experimental state is painted as green READY.

## SecuritySessionsView.kt
`apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/security/SecuritySessionsView.kt`

- **Inline styles removed: 0** — already migrated. Header `shell-page-title` /
  `shell-page-subtitle`; revoke + audit cards `shell-section-card`; headings/bodies
  via `ShellPanelSupport.sectionTitle` / `sectionSubtitle`; `shell-action-button`
  (Refresh audit) and `shell-action-button-danger` (Revoke token / Revoke all /
  Revoke current); status chip via `ShellPanelSupport.statusPill("Sessions")` +
  `applyTone(...)`; audit rows reuse `shell-section-title` / `shell-section-subtitle`;
  placeholder uses `shell-placeholder` / `shell-placeholder-body`. No inline `-fx-*`,
  `setStyle(...)`, or hex.
- **Emojis removed: 0** — none. Non-ASCII is legitimate data/typography: `·`
  metadata separators in `auditRow`, `…` in progress strings ("Revoking token…"),
  and the Cyrillic fallback "Аудит временно недоступен".
- **False-READY / mock fixed: 0** — OWNER-only view backed by the real auth-service
  audit trail. The pill starts muted; the "Ready" / `shell-status-tone-success` write
  fires only after `readModel.listAudit()` / revoke calls succeed. Forbidden/failed
  paths use `shell-status-tone-error`. Honest; left as-is.
- **Inline styles intentionally kept: none.**

## SmartHomeView.kt
`apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/smarthome/SmartHomeView.kt`

- **Inline styles removed: 0** — thin layout wrapper only. The outer `ScrollPane`
  carries `shell-route-scroll`; the inner `VBox` carries `shell-smart-home-view`
  (padding set via `Insets`, not inline CSS). It hosts the legacy `DevicesTab`
  content plus `IntentView` and `ScenesView`. No inline `-fx-*`, `setStyle`, hex,
  status text, or buttons live in this file.
- **Emojis removed: 0** — none.
- **False-READY / mock fixed: 0 (not applicable in scope).** SmartHomeView.kt has
  no status text, so the "mock provider shown as real" wording cannot be corrected
  here — it would live in the hosted sub-views (`DevicesTab` / `IntentView` /
  `ScenesView`), which are OUTSIDE the six-file scope. Verified for context that
  `DevicesTab` renders `"Provider: ${device.provider}"` from live device data
  (honest — echoes the actual provider, no hardcoded "real" claim). Flagged for a
  follow-up wave if a specific sub-view string overstates the shipped default.
- **Inline styles intentionally kept: none.**

## AgentSwarmView.kt
`apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/agentswarm/AgentSwarmView.kt`

- **Inline styles removed: 0** — already migrated. `shell-page-title` /
  `shell-page-subtitle`; role/trigger/report/tasks cards `shell-section-card`;
  `ShellPanelSupport.sectionTitle` / `sectionSubtitle`; `shell-action-button` /
  `shell-action-button-danger` (Reject); read-only TextAreas use
  `diagnostics-readonly-area`; role + task chips via `ShellPanelSupport.statusPill`
  + `applyTone(...)`. No inline `-fx-*`, `setStyle`, or hex.
- **Emojis removed: 0** — none. Non-ASCII is legitimate: `·` separators in card
  titles, `…` in progress strings, and `•` bullets inside the *report text content*
  built by `formatReport(...)` (data rendered in a read-only TextArea, not UI chrome).
- **False-READY / mock fixed: 0 (already honest).** This is explicitly a dry-run /
  approval-gated experimental panel: the subtitle spells out the `dryRun=true`
  default; role pills tone `sandboxRequired → warning` else `info`; task pills use
  `isAwaitingApproval → warning` and `statusTone` (`COMPLETED → success`,
  `FAILED/CANCELLED → error`, `RUNNING/QUEUED → info`, else `muted`). The pill starts
  muted and only reaches "Ready"/success after a real agent-service call. No
  non-ready state is painted green.
- **Inline styles intentionally kept: none.**

## MediaJobsView.kt
`apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/media/MediaJobsView.kt`

- **Inline styles removed: 0** — already migrated. Header `shell-page-title` /
  `shell-page-subtitle`; jobs card `shell-section-card`; `ShellPanelSupport` helpers;
  `shell-action-button`; progress bars use the view-local `media-job-progress-bar`
  class; mode + status chips via `ShellPanelSupport.statusPill` + `applyTone(...)`.
  The `/css/media-jobs.css` stylesheet load is left intact per the task note. No
  inline `-fx-*`, `setStyle`, or hex.
- **Emojis removed: 0** — none. Non-ASCII is legitimate: `·` separators, `…` in
  "Mode: …" and progress strings, the `—` no-progress placeholder label, and the
  Cyrillic fallback "Медиа-сервис временно недоступен".
- **False-READY / mock fixed: 0 (already honest — the key screen for rule 3).**
  `renderModeBadge` maps a MOCK provider mode to `shell-status-tone-warning` (amber),
  `REAL → success`, `MIXED → info`, else `muted`; the badge starts muted
  (`statusPill("Mode: …")`). A mock/stub media backend therefore renders amber and
  never green. Job `statusTone` is honest (`COMPLETED → success`,
  `FAILED/CANCELLED → error`, `RUNNING → info`, else `muted`).
- **Inline styles intentionally kept: none.**

## SettingsView.kt
`apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/settings/SettingsView.kt`

- **Inline styles removed: 0** — already migrated. `shell-page-title` /
  `shell-page-subtitle`; cards `shell-section-card` (+ CSS-backed
  `settings-section-card`); `shell-section-title` / `shell-section-subtitle`;
  `shell-action-button` (Save / Re-check) and `shell-action-button-danger` (Logout);
  the form grid, field/value labels, and service-check rows use pre-existing
  CSS-backed `settings-*` classes (defined in `shell.css`, not inline); the local
  `statusPill()` / `applyTone()` emit `shell-status-pill` + `shell-status-tone-*`.
  No inline `-fx-*`, `setStyle`, or hex.
- **Emojis removed: 0** — none (field separators are the ASCII `|`).
- **False-READY / mock fixed: 0** — feedback + service-summary pills start muted and
  are toned honestly (`ONLINE → success`, `UNAUTHORIZED → warning`, `OFFLINE → error`;
  save/logout feedback `success` / `error` / `warning`). All driven by real
  `DesktopServiceHealthChecker` probes and config saves; nothing mock rendered as ready.
- **Inline styles intentionally kept: none** — the `settings-*` classes are CSS
  stylesheet rules, not inline `style=` attributes on nodes.

## PcControlView.kt
`apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/pccontrol/PcControlView.kt`

- **Inline styles removed: 0** — thin `BorderPane` wrapper only. Carries
  `shell-pc-control-view` and hosts the legacy `PcControlTab` content inside a
  `shell-route-scroll` `ScrollPane`. No inline `-fx-*`, `setStyle`, hex, status text,
  or buttons live in this file.
- **Emojis removed: 0** — none.
- **False-READY / mock fixed: 0 (not applicable)** — no status surface in this file.
- **Inline styles intentionally kept: none.**

### Batch summary

| File | Inline removed | Emoji removed | False-READY/mock fixed |
|------|:--:|:--:|:--:|
| SecuritySessionsView.kt | 0 | 0 | 0 |
| SmartHomeView.kt | 0 | 0 | 0 |
| AgentSwarmView.kt | 0 | 0 | 0 |
| MediaJobsView.kt | 0 | 0 | 0 |
| SettingsView.kt | 0 | 0 | 0 |
| PcControlView.kt | 0 | 0 | 0 |

All six screens were already conformant with the shared design system before this
pass (no inline visual `-fx-*`, no `setStyle`, no hardcoded hex, no decorative
emoji), so **zero `.kt` edits were made** — the files are byte-identical and there
are no dangling references. The honesty audit passed: `MediaJobsView` renders a MOCK
provider mode as amber warning (not green), `AgentSwarm` gates its experimental
dry-run/approval states with muted/info/warning tones, and every "Ready"/success
write across the batch is a genuine post-probe result rather than a hardcoded green.
The one honesty item that could not be actioned in scope is the SmartHome
mock-provider wording, which lives in out-of-scope sub-views (`DevicesTab` /
`IntentView` / `ScenesView`) and is flagged above for a follow-up wave. All
referenced tone/shell/`settings-*`/`media-job-*` classes are defined in
`jarvis-design.css` / `shell.css` / `media-jobs.css`. `media-jobs.css` load left intact.
