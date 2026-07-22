# Wave — Settings three-region layout

Branch: `feat/complete-ui-ux-overhaul`
Scope: `SettingsView.kt` + two new shared components + one E2E test. Edit-only, no Maven, no API/threading-contract changes beyond the FX-thread fix below.

## Goal

Give Settings a stable **three-region** layout so its actions are always reachable — including at 200% display scaling where the effective window is small.

## Regions

```
┌───────────────────────────────────────────────┐
│ FIXED HEADER   "Settings" + dynamic subtitle    │  ← never scrolls
├───────────────────────────────────────────────┤
│ SCROLLABLE BODY (ScrollPane)                    │
│   feedback row                                  │
│   Environment & endpoint policy                 │
│     └ TitledPane "Advanced: endpoint override"  │  ← collapsed by default
│   Resolved endpoints (+ inline probe spinner)   │  every field reachable,
│   General settings                              │  helper text wraps,
│   Service checks (+ Re-check button)            │  no horizontal clipping
│   Account · About                               │
├───────────────────────────────────────────────┤
│ STICKY FOOTER  [unsaved][restart][status] Revert Save │  ← never scrolls off
└───────────────────────────────────────────────┘
```

- **Header** — `BorderPane.top`. Page title + subtitle (subtitle updates with the resolved gateway).
- **Body** — `BorderPane.center` = `ScrollPane(isFitToWidth=true, vbar AS_NEEDED, hbar NEVER, minHeight=0)`. Every control lives here; advanced/technical endpoint-override controls sit under a collapsed `TitledPane` (`E2eFx` descends into TitledPane content, so they stay testable).
- **Footer** — `BorderPane.bottom` = `StickyActionFooter`. Save/Revert + unsaved-changes and restart-required indicators + a transient status pill.

### Why the footer never scrolls off (shell constraint)

`ShellRoot.scrollableDisplay()` shows a view **as-is** when it `is ScrollPane`, otherwise wraps it in an outer `ScrollPane`. A wrapped `BorderPane` would let the whole page (footer included) scroll at small sizes — defeating the sticky footer.

So `SettingsView` **stays a `ScrollPane`** (shell mounts it directly, filling the `StackPane` content host) with `isFitToHeight = true`, `vbar NEVER`. Its single content is a `ScrollableFormPage` (a `BorderPane`, unbounded default `maxHeight`), which `fitToHeight` stretches to exactly the viewport — so the outer pane never scrolls, and **all** vertical overflow is handled by the inner body `ScrollPane`. Header + footer are pinned by the BorderPane; only the middle moves.

## Shared components (reusable, design-system classes only)

- **`org.jarvis.desktop.components.ScrollableFormPage`** — a `BorderPane` with header / scroll-body / footer slots. Exposes `bodyScroll` and `revealAndFocus(node)` (expands any collapsed `TitledPane` ancestors, scrolls the node into view, requests focus).
- **`org.jarvis.desktop.components.StickyActionFooter`** — an action bar (`HBox`, styled `shell-section-card`). Public `primaryButton` / `secondaryButton?`, `onPrimary`/`onSecondary`, and state setters. All visuals reuse existing tokens (`shell-status-pill` + `shell-status-tone-*`, `shell-action-button*`, `shell-section-card`) — no bespoke CSS, no inline colors, no emoji.

`SettingsView` **composes** them (no Settings-only hack): it builds the header, the body VBox, and the footer, then hands them to `ScrollableFormPage`.

## States represented (honest labels / tones)

| State | Where | Label · tone |
|---|---|---|
| unchanged | footer | "No unsaved changes" · muted |
| unsaved-changes | footer | "Unsaved changes" · warning |
| saving | footer | "Saving changes" · info, primary disabled |
| saved | footer | "Saved" · success |
| validation-error | footer | "Enter a valid API gateway URL…" · error |
| backend-error | footer | exception message · error |
| restart-required | footer | "Restart recommended" · warning (persistent) |
| provider-test-in-progress | services pill | "Checking" · info |
| provider-unavailable | services pill | "Endpoints degraded" · error |

Dirty tracking compares live control values against the last-saved `baseline` (`ResolvedDesktopConfig`); programmatic renders are guarded by `suppressDirty`. Restart-required is set after a save that changed locale / endpoint override / gateway URL and is not cleared by re-render.

## Validation, section-switch guard, Escape

- **Validation** runs synchronously on the FX thread before any save. The first invalid field (blank/malformed pinned gateway URL when manual override is on) is revealed (its `TitledPane` expands) and focused via `formPage.revealAndFocus(field)`; the footer shows a validation-error and no persistence occurs.
- **Unsaved-changes handling** is explicit: a **Revert** secondary action resets editable fields to the saved baseline, and the unsaved/restart indicators make pending state visible rather than silently discarding it.
- **Escape is safe**: a `KEY_PRESSED` filter consumes `ESCAPE` without discarding edits (no accidental cancel).

## Threading fix (FX thread was blocked)

Root cause: `AppConfig.reload()` / `saveSettings()` → `DesktopConfigService.resolveCurrent()` → `LocalRuntimeEndpointDetector.detectActive()` performs a **synchronous HTTP readiness probe** (1s connect + 1s read). The old `onRouteActivated()` called `AppConfig.reload()` **on the FX thread** (via `syncCurrentConfig`), and `saveSettings()` ran the persist+re-resolve on the FX thread too — freezing the UI on a slow/unreachable runtime.

Fix (matches AnalyticsView/DiagnosticsView executor pattern):
- **Config load** — `loadConfigInBackground()` runs `AppConfig.reload()`/`current()` on the single-thread `worker`, shows an inline `ProgressIndicator` on the Resolved-endpoints card only, and posts the render back via `Platform.runLater`.
- **Save** — validation stays on FX; `AppConfig.saveSettings(...)` runs on `worker`; footer shows "Saving" (primary disabled); success/failure re-render on `Platform.runLater`.
- **Service checks** — already backgrounded; kept.

No API surface or threading contract changed elsewhere.

## Files changed

- `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/settings/SettingsView.kt` (rewritten to compose the three-region layout + threading fix)
- `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/components/ScrollableFormPage.kt` (new)
- `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/components/StickyActionFooter.kt` (new)
- `apps/desktop-javafx/src/test/kotlin/org/jarvis/desktop/e2e/settings/SettingsLayoutE2eTest.kt` (new)

## Tests (`SettingsLayoutE2eTest`, headless `E2eFx`, dead client)

1. `long settings body scrolls while the Save action stays out of the scroll body` — body content is taller than a small (520×300) window; Save is reachable but **not** a descendant of `bodyScroll`; body is fit-to-width, vbar AS_NEEDED, hbar NEVER; the outer view is fit-to-height with vbar NEVER (footer cannot scroll off).
2. `saving with an invalid gateway url reveals and focuses the field below the fold` — pinning + blanking the gateway URL then firing Save expands the collapsed advanced pane, makes the field the scene focus owner, surfaces a validation-error, and never reports success/persists.
3. `keyboard focus reaches every form field in the scroll body` — after revealing advanced options, every primary input is focus-traversable, reachable inside the scroll body, and can hold keyboard focus (what Tab lands on).

Not run here (no Maven). Verified the two production components + rewritten view type-check against the built project classes (the only diagnostics are the pre-existing `replaceFirstChar`/`titlecase` calls in the unchanged `LocaleOption`, which require Kotlin ≥1.5 — the repo builds on Kotlin 1.9.20).
