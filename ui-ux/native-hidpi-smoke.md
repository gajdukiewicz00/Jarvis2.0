# Native Linux HiDPI smoke — procedure + results

**Explicit non-equivalence:** the deterministic `Scale`-transform snapshots (`ShellChromeSnapshotTest`,
`ui-ux/final/shell/scaling/`) are accepted as *rendering* tests only. They render a JavaFX node
through a `Scale(s)` transform under the software (Monocle) pipeline — they do **not** exercise the
OS/GTK scaling path, real popup/window placement, work-area clamping, or multi-monitor movement.
This document covers the OS-level path and must never be conflated with the Scale-transform snapshots.

## Environment on this machine (detected)
- Session: **X11** (`XDG_SESSION_TYPE=x11`, `DISPLAY=:1`; no Wayland socket).
- Monitors (`xrandr`): virtual screen `3840×1080`; **HDMI-0** connected primary `1920×1080+1920+0` @60Hz.
  A second head exists in the virtual screen (multi-monitor movement is testable).
- So a real (non-headless) JavaFX `Stage` **can be shown and scaled here** — execution is in scope,
  not documentation-only.

## Scaling mechanisms (JavaFX on Linux/GTK)
JavaFX uses the GTK glass backend on Linux. Scaling is driven by, in order of usefulness here:
- **`-Dglass.gtk.uiScale=<f>`** — JavaFX's own render scale; accepts fractional values
  (`1.0`, `1.5`, `2.0`) and drives `Screen.outputScaleX/Y` + `Stage` render scale. **Primary knob.**
- **`GDK_SCALE=<int>`** — integer GTK scale (`1`, `2`); whole-number only.
- **`GDK_DPI_SCALE=<f>`** — text/DPI scale, composes with `GDK_SCALE` for fractional effect
  (e.g. `GDK_SCALE=2 GDK_DPI_SCALE=0.75` ≈ 150%).

## Procedure (100% / 150% / 200%)
Run the app/smoke against `DISPLAY=:1` once per scale and inspect the surfaces:

| Scale | Command (render knob) |
|---|---|
| 100% | `-Dglass.gtk.uiScale=1.0` |
| 150% | `-Dglass.gtk.uiScale=1.5` |
| 200% | `-Dglass.gtk.uiScale=2.0` |

Surfaces to exercise at each scale: **Settings** (scrollable form + sticky footer), a
**ScrollableDialog** (destructive + long body), the **command palette** (Ctrl+K overlay),
**Voice** (primary controls), **Home** (daily dashboard).

Checks at each scale:
- [ ] **Popup placement** — Ctrl+K palette overlay and any menu appear anchored correctly, not
      offset by the scale factor.
- [ ] **Dialog work-area bounds** — `ScrollableDialog` is capped to ≤80% of `Screen.visualBounds`
      (`MAX_HEIGHT_FRACTION`) and stays within the *scaled* work area; buttons never fall off-screen.
- [ ] **Tooltips** — truncated-cell tooltips (Finance/Planner long RU/PL names) show and are placed
      at the pointer, readable at 200%.
- [ ] **ComboBox popups** — Settings language `ComboBox` / any dropdown opens aligned to its control.
- [ ] **Text wrapping** — RU/PL long labels wrap (not clip) in pills, section titles, table headers.
- [ ] **Window minimum size** — the Stage `minWidth/minHeight` keeps primary actions reachable at
      200%; the window cannot be shrunk below usability.
- [ ] **Multi-monitor movement** — drag the Stage from HDMI-0 to the second head; render scale and
      popup anchoring stay correct across the move (both heads are `1080p` here, same scale).

## Execution harness
`scripts/native-hidpi-smoke.sh` launches a small real-Stage smoke (`NativeHiDpiSmoke`) on `DISPLAY=:1`
at each `glass.gtk.uiScale`, prints `Screen.getScreens()` (multi-monitor + outputScale), stage
render scale, and popup/screen bounds, and captures a PNG per scale via the OS (`import`/`scrot`) so
placement is verified against the real compositor, not a scene snapshot.

## Results
_(Filled during the verification phase, after the module compiles. Each row records: launched OK,
outputScale reported by JavaFX, min-size honored, popup/dialog/tooltip/combo placement, wrapping,
multi-monitor move, and the captured PNG path. Any check that could not run in this environment is
marked NOT-RUN with the reason — never claimed as passed.)_

| Scale | Launched | JavaFX outputScale | Min-size | Popup/Dialog/Combo placement | Wrapping | Multi-monitor | PNG |
|---|---|---|---|---|---|---|---|
| 100% | _pending_ | | | | | | |
| 150% | _pending_ | | | | | | |
| 200% | _pending_ | | | | | | |
