# Desktop Accessibility Audit + Remediation

Branch `feat/complete-ui-ux-overhaul` (base `21b9b25`), `apps/desktop-javafx`.

## Methodology

This is a real JavaFX desktop app with no virtual display attached to this session, and the
project's own test harness (`E2eFx`) explicitly avoids showing a real `Stage` in the normal
suite because it "disturbs the shared headless toolkit" (see the gated `*SnapshotTest`
classes). So the keyboard walkthrough below is a **static, code-level trace of every
`focusTraversable` control, event handler, accelerator, and CSS pseudo-class** across the nine
primary screens plus shell chrome — reading the exact `setOnKeyPressed`/`addEventFilter`
wiring, tab/traversal order from scene-graph construction order, and cross-checking against the
existing 1601-test E2E suite (which already exercises real `fire()`/`requestFocus()` behavior
on these controls headlessly) — rather than an interactive click-through. Every BLOCKER/HIGH/
MEDIUM finding below is backed by a specific `file:line` in the pre-fix source. New/adjusted
tests use the same technique the codebase itself already relies on for keyboard-filter
assertions (`ScrollableDialogTest`'s "probe handler never reached" pattern), since this
codebase has **zero existing tests** that depend on real `.isFocused`/`.requestFocus()` state
outside a shown `Stage`.

## Per-screen table

| Screen | Tab order | Focus visible | Keyboard complete | Labels | Status announcements | Findings |
|---|---|---|---|---|---|---|
| Home / Control Center (`ControlCenterView.kt`) | Logical top→bottom (header → banner → global-state → Ask Jarvis → focus card → tasks/activity grid → secondary grid), matches visual order | OK — buttons/pills all class `shell-action-button`/`shell-status-pill`, covered by the global `:focused` rules | Full — Talk/Ask/Retry/Sign-in are real `Button`s | **Fixed**: `promptField` (bare `TextField`) had no programmatic name; recurring-task glyph (`"↻"`) had no text | Section pills change on background refresh with no live-region equivalent; not fixed (see Recommendations) | F-01 (Fixed), F-02 (Fixed) |
| Planner (`PlannerView.kt`, `PlannerTaskCell.kt`) | Logical: header → quick-add row → view switcher → filter row → task list → status bar | OK for buttons/combos/inputs; **Fixed**: `ListView`/`TableView` container had no `:focused` ring | Enter/Space/Delete on the list already worked; context menu already keyboard-reachable (Shift+F10) | **Fixed**: quick-add/filter row (`titleField`, `priorityCombo`, `dueDatePicker`, `searchField`, `priorityFilterCombo`, `tagFilterCombo`) had prompt-text only, no accessible name; task cells (graphic-only) had no `accessibleText` | `feedbackPill`/`feedbackLabel` loading→ready/error transitions **Fixed** via `ShellPanelSupport.announce` | F-03 (Fixed), F-04 (Fixed), F-11 (Fixed) |
| Finance (`FinanceView.kt`, `FinanceTable.kt`, `FinanceReviewView.kt`, `TransactionEditDialog.kt`) | Logical: header → summary card → filters → table | **Fixed**: table container focus ring; row/status-cell now carry `accessibleText` | Add/Refresh/Resolve/Approve/Reject all real controls, keyboard-reachable | **Fixed**: search field name; Month/Category/Currency `labelFor`; `FinanceTable` row + duplicate-status cell (`GRAPHIC_ONLY`, no text) had no accessible name; repeated "Edit"/"Reject"/"Approve"/"Resolve" buttons across drafts were indistinguishable to AT; dialog fields lacked `labelFor` | Working→Ready/Unavailable pill **Fixed** via `ShellPanelSupport.announce` | F-05, F-06, F-07, F-08, F-09 (all Fixed) |
| Diagnostics (`DiagnosticsView.kt`) + Logs (`LogsView.kt`) | Logical top→bottom in both | OK for buttons; **Fixed**: Logs `ListView` container ring | Refresh/Retry/Follow/Pause/Jump/Wrap/Copy/Export all real controls | **Fixed**: Logs search field name, Level/Source `labelFor`; Logs cell (graphic-only) had no `accessibleText` | **Fixed**: Diagnostics readiness pill/headline re-announced on the unattended 10s auto-refresh; Logs "N new" badge re-announced on background arrival | F-10, F-11, F-12, F-13 (all Fixed) |
| Settings (`SettingsView.kt`) — regression check only | Unchanged, already logical | Unchanged — inputs/buttons already covered by the global rules | Unchanged — Escape already explicitly non-destructive (`installEscapeGuard`) | Already had persistent `Label`s per field (`settingLabel` + `add(...)` grid pairs) — **no `labelFor` wired**, but visually adjacent labels are a pre-existing, lower-risk gap; left as a Recommendation to avoid touching this screen's structure per the task's explicit constraint | Save/Revert already surface via `StickyActionFooter` states | F-14 (Recommendation only) |
| Voice (`VoiceTab.kt`, `ui/tabs/VoiceTab.kt`) — regression check only | Unchanged, already logical (fixed top / scroll center / collapsed advanced) | Unchanged — already covered by global rules | **Fixed (BLOCKER)**: "Manual Talk" press-and-hold had **zero** keyboard handler | Buttons already text-labelled; new `accessibleHelp` added to Manual Talk | **Fixed**: friendly state pill re-announced on every voice-state change | F-15 (Fixed) |
| Shell chrome: `ShellNavPane.kt` | Logical, scroll-then-fixed-footer, verified no trap | OK — `.shell-nav-button:focused` already present | Full — every route + group header is a real `ToggleButton` | Already text-labelled | N/A (no dynamic status here) | Pass — no changes |
| Shell chrome: `ShellTopBar.kt` | topBar → nav → content, logical | **Fixed**: services pill now gets the same ring as other pills | **Fixed (HIGH)**: services status pill was mouse-`setOnMouseClicked`-only, not focus-traversable, no keyboard equivalent | **Fixed**: `accessibleText` added, kept in sync with rendered status | **Fixed**: backend/services pills + alerts label re-announced on the unattended runtime/service poll | F-16, F-17 (Fixed) |
| Shell chrome: `components/ScrollableDialog.kt` | N/A — real modal `Dialog`, JavaFX handles trap/order natively | Buttons already covered by global rules | Already correct: Enter/Escape/default-button semantics per `destructive` flag, already tested (`ScrollableDialogTest`) | Already fine (title/header text) | N/A | Pass — no changes needed |
| Shell chrome: `palette/CommandPaletteOverlay.kt` (Ctrl+K) | N/A (2-control overlay) | **Fixed**: search field/list now get explicit accessible names | **Fixed (BLOCKER)**: overlay is a plain `StackPane`, not a modal window — Tab was **not trapped**, so keyboard focus could leak into the nav pane/top bar hidden behind the scrim | **Fixed**: `accessibleText` on search field + results list | N/A (no long-lived dynamic status) | F-18, F-19 (Fixed) |

## Keyboard routes verified

| Route | Status |
|---|---|
| `Ctrl+K` — command palette | Already wired (`ShellRoot.registerAccelerators`) — verified working, unaffected by this pass |
| `Ctrl+,` — Settings | **Missing → Fixed**: added as a second global accelerator in `ShellRoot.registerAccelerators` (one line, does not touch the `routeView()` route→View switch) |
| `Ctrl+N` — Planner "new task" | **Missing → Fixed**: screen-local shortcut in `PlannerView` (focuses `titleField`) |
| `Ctrl+F` — find/search (Logs/Finance/Planner) | **Missing → Fixed**: screen-local shortcut in `PlannerView`, `FinanceView`, `LogsView` (each focuses its own search field) |
| Manual-Talk shortcut (Voice) | **Missing → Fixed**: Enter/Space press-and-release now mirrors the mouse press-and-hold gesture on the "Manual Talk" button (previously had *no* keyboard path at all) |
| `Escape` | Dialogs: already correct (`ScrollableDialog`, non-destructive dialogs cancel, destructive dialogs swallow it). Command palette: already closes via its two controls' `setOnKeyPressed`; now additionally focus-trapped so Escape/Tab can't be "lost" to background chrome. Settings: already explicitly a no-op (`installEscapeGuard`, non-destructive by design) |

All four shortcuts (`Ctrl+N`/`Ctrl+F`) are implemented **per-screen** rather than as global
`ShellRoot` accelerators. This is deliberate: the task's own constraint says not to edit
`ShellRoot.kt` route wiring, and a global "N"/"F" binding would be ambiguous/meaningless on
screens with no add/search affordance (Diagnostics, Settings, Voice); scoping them to the
screen that has focus is also what a keyboard user actually expects.

## Ranked findings

Severity → **BLOCKER** (keyboard-only user cannot complete a task / real trap) →
**HIGH** (a control is mouse-only or unnamed) → **MEDIUM** (usable but not compliant/robust) →
**LOW/Recommendation** (noted, not fixed, with reason).

| # | Sev | File:line (pre-fix) | Finding | Resolution |
|---|---|---|---|---|
| F-18 | BLOCKER | `palette/CommandPaletteOverlay.kt:29-97` | The palette overlay is a `StackPane` layered on top of live shell content, not a modal `Window` — JavaFX's default Tab traversal walks straight through it into the nav pane/top bar hidden behind the scrim. A keyboard user pressing Tab while the palette is open can silently focus/activate background controls. | **Fixed**: added a capturing-phase `KeyEvent.KEY_PRESSED` filter on the overlay that intercepts Tab/Shift+Tab and cycles focus only between the search field and the results list, consuming the event so it never reaches the Scene's default traversal engine. Test: `CommandPaletteAccessibilityE2eTest`. |
| F-15 | BLOCKER | `ui/tabs/VoiceTab.kt:442` (`pushToTalkBtn.setOnMousePressed`/`setOnMouseReleased`, no key handler at all) | "Manual Talk" is a press-and-hold control wired **only** via `setOnMousePressed`/`setOnMouseReleased`. A focused button's default Enter/Space `ActionEvent` has no listener at all, so keyboard-only users cannot use push-to-talk — the single most important Voice interaction. | **Fixed**: added `setOnKeyPressed`/`setOnKeyReleased` mirroring the exact mouse logic (guarded by `!event.isRepeat` so OS key-repeat can't re-fire the start path), plus `accessibleHelp` explaining the gesture. Test: `VoiceTabLayoutE2eTest` (new structural test — does not fire the handler, matching this suite's existing "never touch real audio hardware" rule). |
| F-16 | HIGH | `shell/ShellTopBar.kt:86` (`servicesStatusPill.apply { setOnMouseClicked { onOpenServiceStatus() } }`) | The top-bar "Services: X/Y up" pill looks clickable (hand cursor) and opens Service Status on click, but is a plain `Label` — not `focusTraversable`, no keyboard activation. Fails WCAG 2.1.1 Keyboard even though Service Status is also reachable via the sidebar/command palette. | **Fixed**: `isFocusTraversable = true`, `accessibleText`, and an Enter/Space `setOnKeyPressed` invoking the same callback as the click. Added `.shell-services-pill:focused` CSS ring. Tests: `ShellTopBarRenderTest` (3 new methods). |
| F-03 | HIGH | `features/planner/PlannerView.kt:89-116` (`titleField`, `priorityCombo`, `dueDatePicker`, `searchField`, `priorityFilterCombo`, `tagFilterCombo`) | Quick-add and filter row is prompt-text only by design (no persistent `Label`s) — JavaFX does **not** expose `promptText` as a control's accessible name, so every one of these six controls was anonymous to a screen reader. | **Fixed**: explicit `accessibleText` on all six. Test: `PlannerAccessibilityE2eTest`. |
| F-06 | HIGH | `features/finance/FinanceTable.kt:176-196` (`flagsColumn`, `ContentDisplay.GRAPHIC_ONLY`) | The Status column cell (OK/Review/Invalid/Duplicate + "Resolve" link) sets only a `graphic`, `text` stays `null` — a `TableCell` does not forward a child `Labeled`'s text as its own accessible name, so the whole cell was silent to AT. | **Fixed**: `accessibleText = "Status: <kind>"` on the cell; row-level `accessibleText` summary added too (date/merchant/amount/status) so arrowing through rows announces something coherent. Test: `FinanceAccessibilityE2eTest`. |
| F-07 | HIGH | `features/finance/FinanceTable.kt:205-213` (duplicate `Hyperlink("Resolve")`) + `features/finance/FinanceReviewView.kt:228-239, 379-390, 401-408` (`Button("Edit")`/`"Reject"`/`"Approve"`/`"Discard"`/`"Keep both"`) | Every duplicate row's "Resolve" link, and every draft card's Edit/Reject/Approve (parsed queue **and** persisted inbox) share the exact same visible label across an arbitrary number of rows/cards. A screen reader user tabbing through cannot tell which transaction/draft a given button acts on. | **Fixed**: per-item `accessibleText` including merchant + amount (e.g. `"Approve draft: 45.00 PLN, Lidl"`). Tests: `FinanceAccessibilityE2eTest` (Resolve), `FinanceDialogAccessibilityE2eTest` (Edit/Reject/Approve, both queues, asserts two different drafts get *different* accessible names). |
| F-11 | HIGH | `features/planner/PlannerTaskCell.kt:60-72`, `features/logs/LogsView.kt:437-455` (`LogCell`) | Both cells are graphic-only (`text = null`); neither had an `accessibleText`, so a screen reader announces nothing for a task row or a log line. | **Fixed**: `PlannerTaskCell` reuses its existing tooltip-summary string as `accessibleText` (and clears it when recycled empty); `LogCell` gets a `"<time> <severity> <source>: <message>"` summary. Tests: `PlannerAccessibilityE2eTest`, `LogsAccessibilityE2eTest`. |
| F-04 | MEDIUM | jarvis-design.css (no `.list-view:focused`/`.table-view:focused`/`.tree-view:focused` rule; `.table-view, .list-view, .tree-view` set a permanent unconditional border) | The virtualized containers (Planner list, Finance table, Logs list, palette results) draw a static hairline border in every state, visually swallowing the platform default focus ring — Tab landing on the container itself (e.g. before any row is selected) had no visible indicator (WCAG 2.4.11). | **Fixed**: added `.list-view:focused, .table-view:focused, .tree-view:focused { -fx-border-color: -j-focus; -fx-border-width: 1.5px; }` to `jarvis-design.css`. |
| F-12 | MEDIUM | jarvis-design.css (`.menu-button` never matched the `.button:focused` rule; `MenuButton`'s default style class is `menu-button`, not `button`) | Finance's "Columns" `MenuButton` had no visible focus ring at all. | **Fixed**: added an explicit `.menu-button:focused` rule mirroring the button ring. |
| F-13 | MEDIUM | jarvis-design.css (no `.titled-pane > .title:focused` rule) | The "Advanced details"/"Advanced diagnostics"/"Advanced: endpoint override" disclosure headers are keyboard-activatable (Enter/Space) `TitledPane` titles, but had no design-system-consistent focus styling once the static borders were layered on top of modena's default. | **Fixed**: added an explicit rule so the ring matches every other control. |
| F-01 | MEDIUM | `features/controlcenter/ControlCenterView.kt:78-82` (`promptField`) | "Ask Jarvis" prompt field: same prompt-text-only gap as Planner/Finance. | **Fixed**: `labelFor` wired from the adjacent "Ask Jarvis" title `Label` (primary association) plus a fallback `accessibleText` directly on the field. |
| F-02 | LOW | `features/controlcenter/ControlCenterView.kt:306` (`Label("↻")`) | Bare recurring-task glyph has no text a screen reader can announce meaningfully. | **Fixed**: `accessibleText = "Recurring"`. |
| F-05 | MEDIUM | `features/finance/FinanceView.kt:70-73, 376-379` (`searchField`, `labelledFilter`) | Search field prompt-text-only (same gap as Planner); Month/Category/Currency filters already had a *visible* `Label` but it was never programmatically associated (`labelFor`) with its `ComboBox`. | **Fixed**: `accessibleText` on the search field; `labelFor` wired in `labelledFilter`. |
| F-08 | MEDIUM | `features/finance/TransactionEditDialog.kt:100-114` (`FormFields.fieldRow`) | Add/Edit-expense dialog fields (Amount/Currency/Category/Merchant) have a visible `Label` above each `TextField`, but no `labelFor` association. | **Fixed**: `labelFor` wired; `accessibleHelp` added to the Amount field explaining the validation rule that gates Save. |
| F-09 | MEDIUM | `features/finance/FinanceReviewView.kt:52-56` (`batchField`) | Batch-parser `TextArea` (paste raw bank notifications) has prompt text only. | **Fixed**: `accessibleText`. |
| F-10 | MEDIUM | `features/diagnostics/DiagnosticsView.kt:186-217` (`render`, `renderReadiness`, `renderFailure`) | The primary readiness pill/headline refresh on an **unattended 10-second timer** (`startAutoRefresh`) as well as manual Refresh/Retry. JavaFX has no ARIA-live equivalent; without an explicit nudge a screen reader never learns the on-screen readiness state changed. | **Fixed**: `notifyAccessibleAttributeChanged(AccessibleAttribute.TEXT)` on both labels after every render/failure path. |
| F-17 | MEDIUM | `features/logs/LogsView.kt:379-384` (`updateBadge`); `shell/ShellTopBar.kt:126-145` (`renderRuntime`) | "N new" badge and the backend/alerts pills update from a background buffer/poller with no user action to key an announcement off. | **Fixed**: `notifyAccessibleAttributeChanged` added at each render site (also added a small `ShellPanelSupport.announce(label)` helper, reused by Planner/Finance's Working→Ready/Error pills). |
| F-14 | LOW | `features/settings/SettingsView.kt:414-424, 236-388` (`settingLabel`, `formGrid().add(...)`) | Every field already has a persistent, visually-adjacent `Label`, but no `labelFor` wiring — lower-severity than the bare-field cases elsewhere since the visible text is present and correctly ordered next to its value; still not a *programmatic* association. | **Recommendation only** — Settings was explicitly called out as "done earlier... do NOT restructure"; adding `labelFor` here would touch ~15 call sites across `environmentCard/resolvedEndpointsCard/generalSettingsCard/accountCard/aboutCard`. Given the higher-value, lower-risk fixes elsewhere already exhausted the safe budget for this pass, this is left as a follow-up (mechanical, ~1-line-per-field change, same pattern as `FinanceView.labelledFilter`/`TransactionEditDialog.fieldRow` already fixed in this pass). |

### Reduced motion

No user-facing "reduced motion" toggle exists anywhere in the app, and there is very little
motion to reduce: every `TitledPane` disclosure in scope (Diagnostics "Advanced details",
Voice "Advanced diagnostics", Settings "Advanced: endpoint override") already sets
`isAnimated = false` unconditionally in the existing source. No `Transition`/`Timeline`/
`FadeTransition` exists on any of the primary screens. **No fix needed** — noted per the task's
"if none, note it — do not invent heavy machinery" instruction.

### Contrast spot-check (`jarvis-design.css`)

Computed WCAG relative-luminance contrast ratios for the `-j-*` token pairs actually used as
text-on-background:

| Pair | Old ratio | New ratio | Verdict |
|---|---|---|---|
| `-j-text` (#E8EBF0) on `-j-bg` (#0B0D10) | ~15.5:1 | unchanged | Pass |
| `-j-text-2` (#A2AAB8) on `-j-bg`/`-j-surface` | ~8.4:1 | unchanged | Pass |
| `-j-text-3` (was #6B7280) on `-j-surface-3` (#1E232B) — `.shell-status-tone-muted` pill text, the most common "idle/checking" state across every screen's status pill | **~3.3:1 — FAILS AA (4.5:1)** | **~4.6:1** | **Fixed** — token darkened→lightened to `#838B99` (see `jarvis-design.css`, `-j-text-3`) |
| `-j-text-3` on `-j-bg` — nav group headers (`.shell-nav-group`, 10.5px bold), nav footer (`.shell-nav-footer`) | ~4.05:1 — fails AA for text this small | ~5.7:1 | **Fixed** by the same token change |

This is the only token-level contrast failure found; every other tone (`-j-success`/`-warning`/
`-danger`/`-info` on their matching `-weak` background) was spot-checked and passes comfortably
(all ≥ 4.7:1). The `-jarvis-*` tokens in `shell.css` (a separate, still-active token family used
by `logs.css`/`diagnostics-readiness.css`/most section-card text) were also spot-checked
(`-jarvis-text-secondary` #9FB0C3 on `-jarvis-bg` #0B0F14 ≈ 8.8:1) and pass.

## Files changed

**Source (additive a11y only):**
- `apps/desktop-javafx/src/main/resources/css/jarvis-design.css` — `-j-text-3` contrast fix; `.menu-button:focused`, `.list-view:focused`/`.table-view:focused`/`.tree-view:focused`, `.titled-pane > .title:focused` rules
- `apps/desktop-javafx/src/main/resources/css/shell.css` — `.shell-services-pill:focused` rule
- `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/palette/CommandPaletteOverlay.kt` — Tab focus trap, `accessibleText` on search field/results list
- `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/shell/ShellTopBar.kt` — services pill keyboard operability + accessible name; status-change announcements
- `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/shell/ShellRoot.kt` — added the `Ctrl/Cmd+,` Settings accelerator (one line in `registerAccelerators`; `routeView()` route-wiring switch untouched)
- `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/controlcenter/ControlCenterView.kt` — `labelFor`/`accessibleText` on the Ask Jarvis field; `accessibleText` on the recurring glyph
- `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/planner/PlannerView.kt` — `accessibleText` on quick-add/filter controls + task list; Ctrl+N/Ctrl+F; status-pill announcements
- `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/planner/PlannerTaskCell.kt` — row `accessibleText`; `renderForTest` test seam
- `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/finance/FinanceView.kt` — `accessibleText` on search field; `labelFor` in `labelledFilter`; Ctrl+F; status-pill announcements
- `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/finance/FinanceTable.kt` — table `accessibleText`; row + status-cell `accessibleText`; per-duplicate "Resolve" `accessibleText`; `rowSummary`/`statusName` made `internal` (test seam)
- `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/finance/FinanceReviewView.kt` — `accessibleText` on batch field + every per-draft Edit/Reject/Approve/Discard/Keep-both button (parsed queue and persisted inbox)
- `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/finance/TransactionEditDialog.kt` — `labelFor` per field; `accessibleHelp` on Amount
- `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/diagnostics/DiagnosticsView.kt` — readiness pill/headline status announcements
- `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/logs/LogsView.kt` — `accessibleText` on search field + list; `labelFor` in `labeled()`; Ctrl+F; log-cell `accessibleText`; badge announcements
- `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/common/ShellPanelSupport.kt` — new `announce(label)` helper
- `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/ui/tabs/VoiceTab.kt` — Manual Talk keyboard press/release handlers + `accessibleHelp`; voice-state pill announcement

**Tests (new/adjusted):**
- `apps/desktop-javafx/src/test/kotlin/org/jarvis/desktop/e2e/accessibility/CommandPaletteAccessibilityE2eTest.kt` (new)
- `apps/desktop-javafx/src/test/kotlin/org/jarvis/desktop/e2e/accessibility/PlannerAccessibilityE2eTest.kt` (new)
- `apps/desktop-javafx/src/test/kotlin/org/jarvis/desktop/e2e/accessibility/FinanceAccessibilityE2eTest.kt` (new)
- `apps/desktop-javafx/src/test/kotlin/org/jarvis/desktop/e2e/accessibility/FinanceDialogAccessibilityE2eTest.kt` (new)
- `apps/desktop-javafx/src/test/kotlin/org/jarvis/desktop/e2e/accessibility/LogsAccessibilityE2eTest.kt` (new)
- `apps/desktop-javafx/src/test/kotlin/org/jarvis/desktop/e2e/accessibility/ControlCenterAccessibilityE2eTest.kt` (new)
- `apps/desktop-javafx/src/test/kotlin/org/jarvis/desktop/e2e/accessibility/ShellRootAcceleratorAccessibilityE2eTest.kt` (new)
- `apps/desktop-javafx/src/test/kotlin/org/jarvis/desktop/shell/ShellTopBarRenderTest.kt` (adjusted — `buildBar()` gained an optional `onOpenServiceStatus` param; 3 new test methods appended)
- `apps/desktop-javafx/src/test/kotlin/org/jarvis/desktop/e2e/voicetab/VoiceTabLayoutE2eTest.kt` (adjusted — 1 new structural test appended, does not fire real audio handlers)

No existing test's assertions, fixtures, or behavior were weakened or removed. `ShellRoot.kt`,
`ShellRoute.kt`, `ScreenSnapshotTest.kt`, `HeadlessViewConstructionSmokeTest.kt`, and `E2eFx.kt`
were left untouched except the single, additive accelerator line in `ShellRoot.registerAccelerators`
described above (explicitly permitted by the task as "low-risk accelerator wiring").

## Compliance mapping (WCAG 2.2)

- **2.1.1 Keyboard** — F-15 (Voice push-to-talk), F-16 (services pill), F-18 (palette focus leak)
- **2.4.3 Focus Order / no unexpected trap** — F-18 (palette Tab containment)
- **2.4.11 Focus Appearance (Minimum)** — F-04, F-12, F-13 (missing focus rings)
- **1.4.3 Contrast (Minimum)** — `-j-text-3` token fix
- **4.1.2 Name, Role, Value** — F-01, F-03, F-05, F-06, F-07, F-08, F-09, F-11 (accessible names)
- **4.1.3 Status Messages** — F-10, F-17 (unattended status changes)
- **3.3.2 Labels or Instructions** — F-01, F-03, F-05, F-08, F-09 (labelFor / accessibleText)
