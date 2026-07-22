# Wave 4 — Global Ctrl+K Command Palette

A keyboard-first command palette that floats over any shell screen. Fuzzy,
grouped, ranked search over navigation targets plus a handful of actions, with a
confirmation gate for dangerous commands.

## Files

### New (`apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/shell/`)

| File | Responsibility |
|------|----------------|
| `PaletteCommand.kt` | `data class PaletteCommand(id, title, group, dangerous, run)` + `PaletteActions` callback bundle. UI-free. |
| `FuzzyMatcher.kt` | Pure, JavaFX-free subsequence matcher + ranker (`match`, `rank`). Testable in isolation. |
| `CommandRegistry.kt` | Builds the `List<PaletteCommand>` from an injected `ShellNavigator` + visible routes + `PaletteActions`. |
| `CommandPalette.kt` | The overlay view (scrim + card): search field, grouped/ranked `ListView`, keyboard model, dangerous-command confirmation, empty state. |

### Changed

| File | Change |
|------|--------|
| `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/app/DesktopShellHost.kt` | Wrap the shell in a `StackPane` overlay host; register a scene-level `Shortcut+K` (Ctrl+K / Cmd+K) accelerator that toggles the palette; build the registry + actions. |

`ShellNavPane.kt` and `ShellRoot.kt` were **not** touched (lead owns nav).

### Test (new)

`apps/desktop-javafx/src/test/kotlin/org/jarvis/desktop/e2e/commandpalette/CommandPaletteTest.kt`
— headless E2eFx/JUnit 5, driving the real palette scene graph.

## Command list

Built by `CommandRegistry.commands()`:

**Navigate** (one per visible `ShellRoute`, using the route **display name**, not the microservice name)
- `Control Center`, `Home`, `Brain / AI Chat`, `Voice`, `Memory`, `Finance`,
  `Planner`, `Life`, `Analytics`, … (whatever `ShellRoute.visibleRoutes(...)` returns).
  Each runs `navigator.navigateTo(route)`.

**Actions**
- `Open Settings` → navigate to Settings
- `Open Diagnostics` → navigate to Diagnostics
- `Start Manual Talk` → navigate to Voice (+ trigger seam)
- `Create task` → navigate to Planner
- `Search memory` → navigate to Memory, passing the palette's current query text
  (`actions.searchMemory(queryProvider())`)

Every command is `dangerous = false`. The `dangerous` gate is still wired (see
below) so any future destructive command routes through confirmation — the tests
exercise it with a synthetic dangerous command.

## Keyboard model

Handled on the search field, which keeps focus the whole time:

| Key | Behaviour |
|-----|-----------|
| (open) | Search field is focused (`focusSearchField()`). |
| typing | Fuzzy filter + rank; empty query shows every command, grouped. No match → empty-state placeholder, empty result rows. |
| Down / Up | Move selection across **command** rows only (group headers skipped), kept scrolled into view. |
| Enter | Run the selected command. If `dangerous`, show the confirmation step instead of running. |
| Escape | Back out of the confirmation if shown, otherwise close the palette. |
| Click scrim | Close. Click a row → run it. |

**Ranking** (`FuzzyMatcher`): case-insensitive subsequence; score rewards
contiguous runs, word-boundary hits, and early matches; a later first match is
penalised so `Memory` outranks `Search memory` for query `mem`. Non-subsequences
are dropped. Ties keep input order (stable sort).

**Dangerous gate**: `Enter` on a `dangerous` command swaps the search card for a
confirmation card (`Confirm` / `Cancel`, design-system danger/ghost buttons). The
command only runs after `Confirm`; `Cancel`/`Escape` returns to the list without
running.

## How it opens

`DesktopShellHost.showShell` now wraps `ShellRoot` in a `StackPane` overlay host
and sets that as the `Scene` root, then registers:

```
scene.accelerators[keyCombination("Shortcut+K")] = Runnable { toggleCommandPalette() }
```

`toggleCommandPalette()` builds a `CommandRegistry` from `paletteNavigator`,
`ShellRoute.visibleRoutes(...)`, and the action callbacks, constructs a
`CommandPalette`, adds it to the overlay host, and focuses the search field.
Toggling again (or Escape / scrim click / running a command) removes it.

Design-system classes only (`command-palette-overlay`, `command-palette`,
`command-palette-group`, default `text-field` / `list-view`,
`shell-action-button*`, `shell-placeholder-body`, `shell-section-title`). No
inline styles, no emoji. No blocking work on the FX thread — the listed commands
are all navigation.

## Integration seam (needs lead)

`ShellRoot` keeps its `ShellNavigator` private and exposes no accessor, and it is
off-limits for this wave, so `DesktopShellHost` drives the palette through its own
`paletteNavigator`. To make palette navigation move the **live** shell route, the
lead needs to expose `ShellRoot`'s navigator (a one-line public accessor / a
callback threaded through the `ShellRoot` constructor); `DesktopShellHost` then
passes that navigator into the registry instead. Everything else — open/close,
fuzzy filter, grouping, keyboard nav, dangerous confirmation — is fully functional
today. Note `ShellRoot` also currently self-registers `Shortcut+K` for its legacy
`palette`-package overlay; the host's accelerator is registered after `Scene`
construction and therefore wins at runtime.

## Tests

`CommandPaletteTest` (headless):
- `fuzzy filter keeps only subsequence matches and ranks the closest first`
- `registry builds navigation commands from route display names and a query-aware memory search`
- `down then enter runs the second command in order`
- `escape closes the palette`
- `a query matching nothing yields an empty result list`
- `a dangerous command routes through confirmation before running`
