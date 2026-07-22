# WAVE 0.1 — PcControlTab JavaFX-thread freeze remediation

Scope: `apps/desktop-javafx`, branch `feat/complete-ui-ux-overhaul`.
Goal: get **all** blocking work off the JavaFX Application Thread (FX thread) in
the PC-control tab, with cancellation on disposal and stale-result discarding,
while preserving behavior. No Maven was run; files were edited only.

## Files changed

| File | Change |
|------|--------|
| `src/main/kotlin/org/jarvis/desktop/ui/tabs/PcControlTab.kt` | Rewrote every action path to run on a bounded background executor; added disposal/cancellation, per-control loading state, timeout + retry, and "latest-intent-wins" status. |
| `src/main/kotlin/org/jarvis/desktop/features/pccontrol/PcControlView.kt` | Wired the shell lifecycle: `onRouteDeactivated()` → `tab.onRouteDeactivated()` (cancel + discard), `onShellShutdown()` → `tab.dispose()` (release executor). |
| `src/test/kotlin/org/jarvis/desktop/e2e/pccontrol/PcControlFxThreadWatchdogE2eTest.kt` | New headless FX-thread watchdog E2E test (added, not run). |

## Blocking calls found (file:line, pre-fix) and the fix

All line numbers refer to the pre-fix `PcControlTab.kt`.

1. **`init` → `checkDependencies()` (line 40 → 289-292)** — called during
   construction, which happens on the FX thread. `systemControl.checkDependencies()`
   runs `isCommandAvailable("which", cmd)` for **6** utilities; each spawns a
   `ProcessBuilder("which", …)` + `waitFor` (SystemControlService line 830-837,
   736-768, capped at 6 s each). Up to ~36 s of subprocess spawns on the FX
   thread at startup.
   **Fix:** `checkDependencies()` now sets the loading text synchronously, then
   runs the probe on the `worker` executor and applies the result via a guarded
   `Platform.runLater`.

2. **"Refresh capabilities" button (line 41-43) → `checkDependencies()`** — same
   6 subprocess probes, on the FX thread, on every click.
   **Fix:** same off-thread path; the Refresh button shows a disabled/loading
   state while probing.

3. **`refresh()` (line 80-82) → `checkDependencies()`** — invoked from
   `PcControlView.onRouteActivated()` on **every route activation**, re-running
   the 6 probes on the FX thread ("process probes on each route activation").
   **Fix:** off-thread; `refresh()` signature preserved.

4. **`executeAction(...)` (line 263-271)** — ran `action()` **directly on the FX
   thread** for every volume / media / app / hotkey / window / scenario / test
   button. Each `SystemControlService` call spawns subprocesses:
   - `pactl`/`wpctl`/`amixer`, `playerctl` (+ a `playerctl -l` status re-read),
     `xdotool`, `notify-send`, `wmctrl` — each `waitFor(6 s)`.
   - `lockScreen()` (SystemControlService 526-560) loops up to 4 commands with
     an **unbounded** `process.waitFor()`.
   - `executeScenario()` chains several of the above (Work Mode = 2× `openApp`,
     etc.).
   - App buttons for `youtube` / `idea` / `discord` fall through to
     `openViaIndex` → builds `SystemAppIndex` (scans `.desktop` dirs + `PATH`) on
     first use — heavy filesystem enumeration, on the FX thread.
   **Fix:** `executeAction(button, description, action)` submits `action()` to the
   `worker`, disables only the originating button while in flight, and applies the
   result on the FX thread. Wired through a new `actionButton(label, description,
   action)` helper (also removes copy-paste in the six control sections).

5. **"Send to Orchestrator" (line 238-249) → `apiClient.post(...)`** — blocking
   `HttpURLConnection` round-trip (ApiClient: 10 s connect + 10 s read timeout,
   plus an auth-refresh retry) on the FX thread inside the button handler.
   **Fix:** `sendCommand(field, button)` posts on the `worker`; success clears the
   field, failure preserves the typed text (unchanged behavior). Loading state on
   the send button; timeout → retry.

## Executor / concurrency model

- One bounded pool per tab: `Executors.newScheduledThreadPool(3)` with daemon
  threads named `jarvis-desktop-pc-control` (mirrors `AnalyticsView` /
  `DiagnosticsView`). Bounded thread count; also used to schedule per-action
  timeouts.
- `launchGuarded(gen, seq, timeoutMs, work, onAlwaysFx, onResultStatusFx,
  onTimeoutAlwaysFx, onTimeoutStatusFx)` is the shared runner: it schedules a
  timeout, submits `work`, and lets whichever fires first "settle" (an
  `AtomicBoolean`), cancelling the loser.
- FX updates go through two guards:
  - `runIfLive { }` — runs if `!disposed`. Used for control re-enable and
    capability truth (must happen even after navigating away so nothing is left
    stuck disabled).
  - `applyStatusUpdate(gen, seq) { }` — runs only if not disposed, the
    generation still matches, and `seq` is the newest status write. This is the
    **stale-result discard**: a late older operation can neither touch a departed
    view nor clobber a newer action's status message.

### Disposal / cancellation

- `generation: AtomicLong` — bumped by `onRouteDeactivated()` and `dispose()`.
  Every task captures the generation at submit time; stale generations are
  dropped in `applyStatusUpdate`.
- `pending: Set<Future<*>>` — tracks submitted work + timeout futures;
  `cancelPending()` cancels them on deactivation/disposal.
- `disposed: Boolean` (volatile) — short-circuits new work; `dispose()` also calls
  `worker.shutdownNow()` to release threads.
- Wiring: `ShellRoot` already calls `onRouteDeactivated()` on navigate-away and
  `onRouteDeactivated()` + `onShellShutdown()` on shutdown; `PcControlView` now
  forwards both to the tab. The executor stays alive across deactivation (so
  re-activation works) and is only shut down on `dispose()`.

### UX requirements

- **Loading state** on the affected control (button disabled + status text).
- **Timeout + retry**: per-action timeouts (action 8 s, command 12 s, dep-check
  10 s); on timeout the status shows a timeout message and an inline `Retry`
  hyperlink appears wired to re-run that exact action.
- **Only the relevant action is disabled**, never the whole screen.
- **Partial results**: capability gating stays per-section (a missing `xdotool`
  disables only Hotkeys/Windows), and each control resolves independently.

## Test added

`PcControlFxThreadWatchdogE2eTest` (headless, E2eFx/Monocle harness, fake slow
backend via a latch-gated `MockWebServer` dispatcher — no real network):

1. `send action does not block the FX thread while the backend stalls` — fires
   the real "Send to Orchestrator" control against a backend that holds the
   request in flight, then asserts the send button shows a loading state and that
   5 `Platform.runLater` round-trips each complete in < 2 s while the action is
   in flight (they would block for the whole stall if the handler ran on the FX
   thread). Then `onRouteDeactivated()` + release → asserts the (now stale)
   success never appears ("Command sent") and the typed text is preserved.
2. `shell shutdown while in flight discards the result and stops accepting work`
   — disposes the tab via `onShellShutdown()` mid-flight, releases the backend,
   asserts the result is discarded, and that a subsequent fire submits no new
   request (`requestCount == 1`).

## Behavior preserved

- Public API unchanged: `PcControlTab(apiClient)`, `tab`, `refresh()`.
- Status/summary strings preserved verbatim (`✓ Command sent: …`, `✗ Failed: …`,
  `✓ Desktop control helper is ready`, `⚠️ Missing: … Install: sudo apt install …`,
  the utilities-ready summary) so the existing `PcControlViewE2eTest` keeps
  passing; the "latest-intent-wins" sequence guard also prevents a background
  capability refresh from racing over the send result.
- The orchestrator payload (`{"text": "<text>"}`) and field clear-on-success /
  preserve-on-failure semantics are unchanged.

## Follow-ups (out of scope for WAVE 0.1)

- `SystemControlService.lockScreen()` still uses an unbounded `process.waitFor()`.
  It now runs on the worker (never the FX thread), so it cannot freeze the UI,
  but it can pin a worker thread; a bounded `waitFor` there would be a tidy
  follow-up. Left untouched to preserve behavior and stay within scope.
- The text-command payload is raw string interpolation (pre-existing); a `"`
  in the command would break the JSON. Preserved as-is; JSON-escaping would be a
  small, separate hardening change.
