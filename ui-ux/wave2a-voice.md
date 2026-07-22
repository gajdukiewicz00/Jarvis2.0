# Wave 2A — Voice Tab Layout Restructure (sticky primary controls)

Branch: `feat/complete-ui-ux-overhaul`
Module: `apps/desktop-javafx`
File: `src/main/kotlin/org/jarvis/desktop/ui/tabs/VoiceTab.kt` (UI STRUCTURE + visual migration ONLY — no WebSocket / AudioRecorder / wake-sidecar / handoff / threading / correlation-id / service-call changes)
Test added: `src/test/kotlin/org/jarvis/desktop/e2e/voicetab/VoiceTabLayoutE2eTest.kt`

## The problem (user's #1 pain)

`VoiceTab.tab.content` was a single tall `VBox`, and the shell (`features/voice/VoiceView.kt`) wraps that whole VBox in one page `ScrollPane`. The primary controls were scattered top-to-bottom (current state near the top; **Manual Talk** + **Stop/Cancel** near the *bottom*, after ~10 wake-config rows; transcript at the very bottom). As the transcript/diagnostics grew, the page scrolled and the user had to scroll to reach the controls needed to give a command.

## The fix — layout regions

The tab's own content is now a **`BorderPane`** with three regions. Only the CENTER scrolls.

| Region | Node | Contents | Scrolls? |
|--------|------|----------|----------|
| **TOP** (fixed) | `VBox` `voice-primary-header` | Page title; **friendly state pill** + state dot; dynamic guidance; **active wake phrase**; **mic summary** + Refresh devices; **PRIMARY ACTIONS**: Manual Talk, Always Listening toggle, Stop/Cancel | **Never** |
| **CENTER** (the only scroll region) | `ScrollPane` `voice-transcript-scroll` (fitToWidth) → `VBox` of Transcription + Response `TextArea`s | live transcript + response | **Yes** |
| **BOTTOM** (collapsed) | `TitledPane` "Advanced diagnostics" `voice-diagnostics-pane` (`isExpanded=false`, `isAnimated=false`) | instructions, wake status line, provider/phrase/mic/threshold controls, wake buttons, Wake Word Live panel, self-test/calibrate | only when expanded |

### The sticky-primary guarantee (works through the outer page ScrollPane)

I may only edit `VoiceTab.kt`, so the outer `ScrollPane` in `VoiceView` stays. The center ScrollPane is given a **bounded** `prefViewportHeight`/`prefHeight = 320` (`TRANSCRIPT_VIEWPORT_HEIGHT`). That keeps the BorderPane's *total preferred height* (top + 320 + collapsed-bottom) within the route viewport, so the **outer** page scrollbar never engages and the top region stays fixed; the transcript overflow is absorbed by the **inner** center ScrollPane instead. Structurally, the primary controls are children of `BorderPane.top`, never of the center ScrollPane — so they cannot scroll away regardless of transcript length or diagnostics expansion.

### Auto-scroll rule (near-bottom follow)

`configureTranscriptAutoScroll()`: the two read-only areas auto-grow to their line count (`applyTranscriptAutoGrow`) so the single center ScrollPane does the scrolling. On new transcript/response text:
- if the user is **near the bottom** → snap to bottom (`vvalue = 1.0`);
- otherwise → **keep position** (don't yank them while they read scrollback).

"Near bottom" is the pure, unit-tested rule `VoiceTab.shouldFollowTranscript(vvalue, threshold = 0.92)` = `vvalue >= threshold`. A `followTranscript` flag is flipped by a `vvalue` listener (guarded by `transcriptProgrammaticScroll` so our own snap isn't mistaken for a user scroll): user scrolls up → stop following; scrolls back near bottom → resume.

## Emoji removed from user-facing strings (6)

Text intent preserved; only the glyph dropped.

| Glyph | Where | Was | Now |
|-------|-------|-----|-----|
| `🎤` | `pushToTalkBtn` init + mouse-released reset | `🎤 Manual Talk` | `Manual Talk` |
| `🔴` | `startManualRecording` | `🔴 Recording...` | `Recording...` |
| `⏹` | `cancelBtn` init | `⏹ Stop / Cancel` | `Stop / Cancel` |
| `↻` | `refreshDevicesBtn`, `wakeRefreshDevicesBtn` | `↻ Refresh devices`, `↻ Refresh Wake Mics` | `Refresh devices`, `Refresh Wake Mics` |

The remaining ~25 emoji in the file are all inside `logger.*` statements / KDoc comments (not user-facing) and were intentionally left byte-identical to keep the diff UI-only and the voice pipeline untouched.

## Inline visual styles removed → shared design-system classes

Every `X.style = "-fx-..."` / hex assignment in the tab was migrated (grep for `\.style =` / `setStyle` now returns **zero** hits). One deliberate minimal-inline remains: the disabled "custom (coming soon)" combo-cell hint (`style = "-fx-text-fill:#999"` inside a `ListCell` factory — runtime cell styling). The 5 companion inline-style constants (`TOGGLE_START_STYLE`, `TOGGLE_STOP_STYLE`, `WAKE_STATUS_INFO/SUCCESS/WARN_STYLE`) were deleted.

| Removed inline style(s) | Replacement |
|-------------------------|-------------|
| headline "Voice Control" | `shell-page-title` |
| status headline bold + `severityColor()` hex (`#555/#E74C3C/#27AE60/#F39C12/#C0392B`) | `shell-status-pill` + `toneForSeverity()` → `shell-status-tone-{info,success,warning,error}` |
| section labels (Transcription/Response/live-panel title) | `shell-section-title` |
| guidance, device info, instructions, all wake-form labels, live-panel value labels, hint | `shell-section-subtitle` |
| toggle `-fx-background-color:#4A90E2/#E74C3C` (start/stop) | `shell-action-button` + `setToggleListeningDanger()` toggling `shell-action-button-danger` |
| cancel `#E74C3C` bg | `shell-action-button` + `shell-action-button-danger` |
| Manual Talk, Refresh, all wake buttons (`-fx-font-size`) | `shell-action-button` |
| wake status line INFO/SUCCESS/WARN hex (runtime) | `applyWakeStatusTone()` → `shell-status-tone-{info,success,warning,error}` |
| Wake Word Live panel border/padding | `shell-section-card` |
| dead-mic warning `#C0392B` | `shell-status-tone-error` |
| combo/spinner `-fx-font-size:11px` | dropped (default) |

Tone changes go through `ShellPanelSupport.applyTone(label, toneClass)` (the same helper `VoiceStatusRow` / Service Status / Planner use), so it swaps the tone class rather than stacking colours.

## Honest states, no raw enums

The primary state pill renders `VoiceUxStatus.compute(vrs).headline` — human words for every visible state (standby → "Voice inactive", listening → "Listening to your command…", transcribing/executing → "Processing…", speaking → "Jarvis is speaking…", no-speech/timeouts, service-unavailable → "Speech recognition unavailable" / "Voice backend unavailable", error/recovery → classified headlines) — with a status **tone**, never an emoji and never a raw `VoiceState`/`ConnectionPhase` enum name. Raw enum values survive only inside the collapsed diagnostics (the "Test Wake Word Setup" JSON: wake provider, sidecar state, mic owner, handoff/session state, formats, providers, latency, last score, correlation id, last error).

## Reduced motion

The tab has no pulsing/animated orb (the state dot is a static `Circle` fill). The one motion source — the diagnostics `TitledPane` expand — is set `isAnimated = false`. Nothing runs a permanent CPU-heavy animation.

## Test — `VoiceTabLayoutE2eTest` (headless E2eFx, dead/fake client)

Built on the same dead-endpoint (`127.0.0.1:1`) construction the sibling voice-tab tests use; never fires "Start Always Listening" (modal) or push-to-talk (real mic); `cleanup()` in `finally`.

1. `primary controls live in the fixed top region and never in the scrolling transcript` — asserts `center is ScrollPane`, and that Manual Talk / Always Listening / Stop-Cancel are descendants of `BorderPane.top` and **not** descendants of `BorderPane.center` (identity check over `E2eFx.allNodes`).
2. `expanding the diagnostics disclosure does not move the primary controls` — asserts the `TitledPane` starts collapsed, re-runs the containment assertions, expands it (`isExpanded = true`), and re-asserts the primaries are still in the fixed top and out of the scroll region.
3. `friendly state label updates on state change and never shows a raw enum` — drives the public `VoiceControlService` (disconnected → microphone-unavailable), asserts the pill text changes to a new friendly headline and never contains a raw `VoiceState`/connection enum token.
4. `transcript auto-follows only when the user is near the bottom` — pins the pure `VoiceTab.shouldFollowTranscript` rule (1.0/0.95 follow; 0.5/0.0 keep position).

Existing `VoiceTabHeadlessTest` / `VoiceTabStatusRenderTest` / `VoiceTabEventSeverityTest` / `VoiceViewE2eTest` assertions remain satisfied (button labels "Manual Talk"/"Always Listening"/"Stop"/"Refresh devices", section labels "Voice Control"/"Transcription:"/"Response:" all preserved; `E2eFx.allNodes` descends into the collapsed `TitledPane` + center `ScrollPane`).

## Not touched (hard constraint)

No change to any WebSocket, `AudioRecorder`, wake-sidecar, microphone-handoff, threading/off-thread, correlation-id, or service-call logic. Every button handler, session callback, and provider-lifecycle path was moved verbatim into the new region-builder methods; only widget placement, style classes, and user-facing label text changed.
