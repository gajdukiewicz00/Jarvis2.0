# Wave — Brain Chat Stable Three-Region Layout

A stable, anchor-safe chat layout for the Brain / AI chat panel: a fixed header,
a scrolling message history, and a composer that never leaves the viewport.
Deterministic auto-follow / jump-to-latest lives in a pure, testable controller.

## Files

### New (`apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/components/`)

| File | Responsibility |
|------|----------------|
| `ChatScrollController.kt` | `ChatScrollLogic` — pure, JavaFX-free follow/jump decisions (`isNearBottom`, `onUserScroll`, `onContentAppended`, `onJumpToLatest`, `anchorVvalueAfterPrepend`). `ChatScrollController` — thin FX adapter binding that logic to a live `ScrollPane`. `ChatFollowState` / `ChatScrollDecision` — immutable state + outcome types. |

### Changed

| File | Change |
|------|--------|
| `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/features/brain/BrainChatView.kt` | Rebuilt the layout as a three-region `BorderPane` (fixed header / scrolling center / fixed composer), wired `ChatScrollController` + a design-system "Jump to latest" button, added fenced-code rendering and a stale-callback guard. LLM/API/streaming semantics unchanged. |

`ShellRoot.kt` was **not** touched (lead owns route mounting).

### Test (new)

`apps/desktop-javafx/src/test/kotlin/org/jarvis/desktop/components/ChatScrollControllerTest.kt`
— JUnit 5; tests 1-4 are plain unit tests over `ChatScrollLogic`, test 5 is a
headless E2eFx layout assertion over the real `BrainChatView` scene graph.

## Layout regions

`BrainChatView` still **extends `ScrollPane`** on purpose: `ShellRoot.scrollableDisplay`
renders a route as-is only when it `is ScrollPane`, otherwise it double-wraps the
route in its own scroller — which would let the composer scroll away. So the outer
`ScrollPane` is configured as a **non-scrolling sizing shell** (`isFitToWidth` +
`isFitToHeight`, both scrollbar policies `NEVER`) that pins its content — the
three-region `BorderPane` — to the viewport. `view.content` is that `BorderPane`
(the existing `BrainChatViewE2eTest` still reads it).

| Region | Node | Behaviour |
|--------|------|-----------|
| **top** | header `VBox` (title + subtitle + status pill + status label) | Fixed. Never scrolls. |
| **center** | `StackPane(messageScrollPane, jumpBar)` | `messageScrollPane` is a `ScrollPane` (`fitToWidth`, hbar `NEVER`, vbar `AS_NEEDED`) over the transcript `VBox`. Long prose wraps; fenced code blocks render as a read-only, non-wrapping `TextArea` (`ai-code-label`) that scrolls **horizontally inside its own node**, never widening the page. The jump button floats bottom-center over the messages (`isPickOnBounds = false`, so only the button intercepts clicks). |
| **bottom** | composer `VBox` (`promptField` + Send/Clear) | Fixed. `BorderPane` gives top+bottom their preferred height first, so the composer stays in the viewport at 1024x768 and at 200% scale; the center absorbs any shortfall. |

Because the composer is `BorderPane.bottom` and the messages are inside the center
`ScrollPane`, the composer is provably **not** a descendant of the scrolling region
(test 5). Expanding a tool/message card grows the center content — which scrolls —
so it can never hide the composer, and there is no nested-scroll trap for prose
(code scrolls only horizontally, within its own `TextArea`).

## ChatScrollController rules

Decision logic is pure (`ChatScrollLogic`) so behaviour is unit-testable without a
toolkit; the controller only performs the impure work.

- **Near-bottom detection** — `isNearBottom(vvalue, vmin, vmax, threshold = 0.95)`:
  the position is normalized over the scroll range; the top 5% of remaining travel
  counts as "at bottom". An empty range is treated as at-bottom. Because a
  `ScrollPane` keeps `vmax = 1.0` even with no overflow, the controller first checks
  real geometry (`contentHeight > viewportHeight`) before trusting the vvalue math.
- **Auto-follow** — while `followEnabled`, appended/streamed content pins to the
  bottom (`onContentAppended` → `scrollToBottom = true`).
- **Follow stops on scroll-up** — a user scroll that is not near-bottom sets
  `followEnabled = false`; new content then no longer yanks the viewport.
- **Re-arm at bottom** — a user scroll back to the bottom re-enables follow and
  clears the jump affordance.
- **Programmatic-scroll guard** — a `programmaticDepth` counter brackets every
  self-driven `vvalue` write; the vvalue listener ignores changes while it is > 0,
  so the controller never mistakes its own scroll for a user gesture.
- **History anchor** — `onHistoryPrepended(previousContentHeight, previousVvalue)`
  uses the pure `anchorVvalueAfterPrepend` to shift the vvalue down by exactly the
  height added above the current view, keeping the same message visually anchored.
  It never changes follow state and never jumps.
- **Stale-callback guard** — `dispose()` detaches the listener and flips an
  `AtomicBoolean`; every `runOnFx` and deferred re-pin drops out after disposal.
  `BrainChatView.onShellShutdown()` calls it, and the view's own async reply/error
  callbacks are gated by the same disposed flag. Nothing blocks the FX thread — the
  network turn runs on the existing single-thread worker and only touches the scene
  graph via `Platform.runLater`.

## Jump to latest

A design-system button (`shell-action-button` + `shell-action-button-primary`)
floats bottom-center over the message area. Its `visible`/`managed` are bound to
`controller.showJumpToLatest`, which is `true` only when new content arrived while
the user is scrolled up. Clicking it calls `controller.jumpToLatest()` →
`onJumpToLatest()` snaps to the bottom, re-arms follow, and clears the signal.

Design-system classes only (`shell-page-title`, `shell-page-subtitle`,
`shell-status-pill` / `shell-status-tone-*`, `shell-section-card`,
`shell-section-title`, `shell-section-subtitle`, `shell-content-scroll`,
`shell-action-button*`, `ai-code-label`, `shell-placeholder*`, existing
`brain-bubble-*`). No inline colors, no emoji.

## Tests

`ChatScrollControllerTest`:
- `user at bottom follows streaming content to bottom`
- `user reading older messages is not pulled down by new content`
- `jump to latest signal appears when content arrives while scrolled up`
- `jumpToLatest returns to bottom and re-enables follow`
- `composer is not a descendant of the message scroll pane` (E2eFx, real scene graph)
- `isNearBottom honours the threshold and treats an empty range as at-bottom`
- `anchor is preserved when older history is prepended`
