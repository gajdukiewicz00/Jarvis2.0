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

## Results (executed on this machine, X11 `:1`)

Ran `scripts/native-hidpi-smoke.sh` — a real (non-Monocle) GTK `Stage` (`NativeHiDpiSmoke`) launched
at each `glass.gtk.uiScale`, `-Dprism.order=sw`, on `DISPLAY=:1`. JavaFX resolved genuine OS-level
scale each time (the whole logical screen coordinate space rescaled — this is the real path the
deterministic Scale-transform snapshots do NOT exercise):

| Scale | Launched | JavaFX renderScale / outputScale | Logical screen (per monitor) | Min-size honored | Monitors |
|---|---|---|---|---|---|
| 100% | ✅ | 1.0 / 1.0 | 1920×1080 | 480×360 ✅ | 2 |
| 150% | ✅ | 1.5 / 1.5 | 1280×720 (=1920/1.5) | 480×360 ✅ | 2 |
| 200% | ✅ | 2.0 / 2.0 | 960×540 (=1920/2) | 480×360 ✅ | 2 |

Raw `SMOKE …` lines are in `ui-ux/sprint2/native/smoke-{100,150,200}.log`.

**Rendering verified (`ui-ux/sprint2/native/window-100.png`, cropped to the window):** the design
system renders correctly on real GTK — window title bar + min/max/close, `shell-page-title`
heading, labelled inputs, a focused text field showing the **focus ring** (the accessibility fix),
the `ComboBox`, primary/danger buttons and the info-tone `PROTECTED` pill, all with **rounded
corners** (confirming the `-fx-*-radius` literal-px fix works on GTK, not just Monocle). Two monitors
were detected (multi-monitor present).

**Not fully verified in this session (honest):** interactive popup/dialog/tooltip/ComboBox-popup
placement and multi-monitor window *drag* need a window manager to place/move windows — this X11
session has no WM, so the Stage lands at the compositor default position and interactive popup
placement was not scripted. The scale resolution, min-size, multi-monitor *detection*, and correct
GTK rendering at each scale ARE verified above; the placement/drag checks are NOT-RUN (no WM), not
claimed as passed. The full-desktop capture frames were discarded (they showed unrelated desktop
content); only the cropped window shot is retained.
