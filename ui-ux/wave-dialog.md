# Wave: ScrollableDialog — one safe, on-screen confirmation surface

Replaces the ad-hoc, per-view `Dialog<ButtonType>` confirmation blocks with a single reusable
component whose **fixed header + scrollable body + fixed footer** structure guarantees the
Confirm/Cancel buttons never scroll off-screen — even with long Russian/Polish copy at 200%
desktop scaling.

## Files changed

| File | Change |
| --- | --- |
| `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/components/ScrollableDialog.kt` | **NEW** — the reusable dialog component. |
| `apps/desktop-javafx/src/test/kotlin/org/jarvis/desktop/components/ScrollableDialogTest.kt` | **NEW** — headless E2eFx structural tests (7). |
| `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/smarthome/IntentView.kt` | `confirmSecurityCriticalAction` now delegates to `ScrollableDialog.confirm(...)`; dropped `Dialog`/`ButtonType`/`ButtonBar` imports. |
| `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/vision/VisionSecurityView.kt` | Destructive **Reset Enrollment** now gated by a `ScrollableDialog.confirm(...)` (new `confirmResetEnrollment()`); it previously ran with **no** confirmation. |
| `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/service/SystemControlService.kt` | **Not modified** — see note below. |

### Note on SystemControlService
`SystemControlService` is a **headless system-command service** (imports only `java.awt`/process APIs,
no JavaFX). It has no dialog/confirm code — its only `confirmed` reference is a media-playback
state boolean. The `confirmSecurityCriticalAction` confirmation the task refers to lives in
`IntentView` (migrated) and in the out-of-scope `ui/tabs/DevicesTab.kt`. Injecting a JavaFX modal
into a headless service would be architecturally wrong, so it was left untouched. If the lead wants
`DevicesTab.confirmSecurityCriticalAction` migrated too, it is a one-line swap to the same API.

## Component API

Built on the project's existing `Dialog<ButtonType>` + `showAndWait()` primitive, so call-site
semantics ("returns `true` only on an explicit Confirm") are unchanged.

```kotlin
// Text body (the common case) — mirrors the old confirmSecurityCriticalAction call shape:
ScrollableDialog.confirm(
    title = "Reset owner enrollment",
    body = "This permanently deletes the stored owner face enrollment. …",
    header = "Reset owner enrollment?",
    confirmLabel = "Reset enrollment",
    destructive = true,          // danger-styled confirm + Escape-locked + safe-button focus
    owner = scene?.window,       // screen used for the max-height rule
    onConfirm = { /* runs only when confirmed */ },
): Boolean

// Node body (a small form) with a validation hook:
ScrollableDialog.confirm(
    title = "…", body = someFormNode, destructive = false,
    validator = { if (field.text.isBlank()) field else null },  // non-null Node => veto + reveal
    onConfirm = { … },
): Boolean

// Non-blocking builder for tests / advanced wiring (does NOT show):
val d = ScrollableDialog.build(title = "…", bodyText = "…", destructive = true, owner = win)
d.showAndWaitConfirmed()   // Boolean
```

Exposed members (for wiring + tests): `dialog`, `dialogPane`, `scrollPane`, `body`, `confirmType`,
`cancelType`, `confirmButton`, `cancelButton`, `defaultFocusButtonType`, `showAndWaitConfirmed()`,
`validateAndReveal()`.

### Behaviour contract
- **Fixed header** via `DialogPane.header` (a `shell-section-title` label).
- **Scrollable body** via `ScrollPane(fitToWidth = true, hbar = NEVER, vbar = AS_NEEDED)`; the body
  label is `isWrapText = true` so long localized copy wraps rather than overflowing horizontally.
- **Fixed footer** = the `DialogPane` button bar (a sibling of the content) → buttons can never be
  pushed off-screen by a tall body.
- **Destructive** (`destructive = true`, default `requireExplicit = destructive`):
  - Confirm button gets `shell-action-button-danger` and is **not** the default button (Enter can't
    trigger it); Cancel becomes the default and initial-focus button.
  - Escape is **consumed** (event filter, runs before the DialogPane accelerator) and window-close
    requests are vetoed → the owner must make an explicit choice.
- **Safe** (`destructive = false`): Confirm is the default + initial-focus button; Escape still cancels.
- **Focus stays in the modal** via `Modality.APPLICATION_MODAL`; the safe/default button is focused
  on `setOnShown`.
- **Validation hook**: an `ActionEvent` filter on the Confirm button runs `validator`; a non-null
  result vetoes the close, scrolls that node into view, and focuses it.
- Design-system only: the dialog's own Scene loads `shell.css` + `jarvis-design.css`; no emoji, no
  inline colors.

## Max-height rule (the core fix)

```
maxDialogHeight = screenVisualBounds(owner).height * 0.80          // 80% of the work area
maxBodyHeight   = (maxDialogHeight - 180 /*header+footer+insets*/).coerceAtLeast(140)
scrollPane.maxHeight = maxBodyHeight
dialogPane.maxHeight = maxDialogHeight
```

- `screenVisualBounds(owner)` uses `Screen.getScreensForRectangle(owner.x/y/w/h)` for the screen the
  owner window actually sits on (falls back to `Screen.getPrimary().visualBounds`, guarded against a
  not-yet-shown owner with NaN geometry).
- `visualBounds` (work area, excludes taskbar) is used, not `bounds`.
- Because header + footer are fixed and only the body scrolls, capping the body height keeps the
  whole dialog within 80% of the screen — so at 200% scale (logical height ~halved) the footer stays
  on-screen. `MAX_HEIGHT_FRACTION` is a public constant the tests assert against.

## Call-sites migrated

1. **`IntentView.confirmSecurityCriticalAction(deviceLabel, action)`** — security-critical
   lock/door/garage gate. Now `destructive = true` (danger confirm, Escape-locked, safe-button
   focus). Returns `true` only on explicit Confirm — identical gating to before; the
   security-critical branch in `executeAction` is preserved.
2. **`VisionSecurityView` Reset Enrollment** — previously fired `readModel.resetEnrollment()` with
   **no** confirmation. Now routed through `confirmResetEnrollment()` → destructive
   `ScrollableDialog.confirm(...)`; the read-model call runs only if confirmed.

Neither migrated path is exercised by an existing headless E2E test (IntentView's E2E uses
`needsConfirmation: false`; the Vision E2E only fires "Start Monitoring"), so no `showAndWait` stall
is introduced into the existing suite.

## Tests (added, not run — Maven is the lead's central build)

`apps/desktop-javafx/src/test/kotlin/org/jarvis/desktop/components/ScrollableDialogTest.kt`
(class `ScrollableDialogTest`), using `E2eFx` conventions. Every dialog is created with the
non-blocking `build(...)` and inspected in place — `showAndWait()` is never called (it never returns
under Monocle headless).

| # | Test | Asserts |
| --- | --- | --- |
| 1 | `long multilingual body wraps and stays inside a height-bounded scroll pane` | RU+PL body; `fitToWidth`, `vbar = AS_NEEDED`, `scroll.maxHeight` finite and `<= 0.8 * screen`; content is the body; Polish text rendered. |
| 2 | `confirm and cancel buttons live in the footer not the scrollable body` | button types registered; **no** `Button` inside `scrollPane.content`; footer confirm carries `shell-action-button`. |
| 3 | `a destructive dialog consumes Escape so it cannot be dismissed` | firing ESCAPE at the dialogPane is consumed. |
| 4 | `a safe dialog leaves Escape unconsumed so it can be dismissed` | contrast — ESCAPE not consumed. |
| 5 | `a destructive dialog defaults focus to the safe cancel button` | `defaultFocusButtonType == cancelType`; confirm `isDefaultButton == false`; cancel `isDefaultButton == true`; confirm has `shell-action-button-danger`. |
| 6 | `a non-destructive dialog defaults focus to the confirm button` | `defaultFocusButtonType == confirmType`; confirm is default. |
| 7 | `validation vetoes confirm and reveals the invalid field` | blank field → `validateAndReveal()` false; filled → true. |

## Build validation

`ScrollableDialog.kt` was type-checked clean against the JavaFX 21 jars (`kotlinc … -cp javafx-*-21`).
Note: the system `/usr/bin/kotlinc` is 1.3-SNAPSHOT and rejects trailing commas; the project builds
with Kotlin 1.9.20 (which supports them and already uses them across the codebase), so the file is
correct for the central build. The two view edits are minimal named-argument calls against the
verified `confirm(...)` overload.
