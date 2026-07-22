# Scroll / reachability matrix — with real rendered evidence

Evidence = actual PNGs rendered by `ShellChromeSnapshotTest` (Monocle) in `ui-ux/final/shell/`, not only structural unit tests. Small heights (300–430px) stand in for the reachability pressure of a small window / 150–200% scale (bigger controls → less fits → scroll must engage). Feature-view page scrolling is provided by the shell's page `ScrollPane` (fitToWidth, vbar AS_NEEDED, hbar NEVER) — verified in `scroll-overflow-report.md`.

| Region | Primary scroll owner | Nested | Sticky area | 224×300 (≈200%) | 1024×430 (≈150%) | Evidence |
|---|---|---|---|---|---|---|
| **Left navigation** | ShellNavPane inner ScrollPane | — | footer "Jarvis · local-first" (fixed) | PASS — scrolls; footer + last groups (Diagnostics/Settings) reachable | — | `nav-h300-top.png`, `nav-h300-bottom.png` (footer visible at bottom) |
| **Voice** | transcript ScrollPane (bounded center) | transcript TextAreas | primary controls in BorderPane.top | — | PASS — Manual Talk / Always Listening / StU-Cancel all visible; transcript scrolls; diagnostics collapsed | `voice-1024x430-small.png`, `voice-1024x768-idle.png`, `voice-1024x768-diagnostics-open.png` |
| Feature pages (Planner/Finance/Memory/Analytics/…) | shell page ScrollPane | virtualized TableView/ListView (not double-wrapped) | — | inherits page scroll | inherits page scroll | prior wave renders + `scroll-overflow-report.md` |

## Proven this wave (real screenshots)
- **Nav reachability**: at a cramped 300px height the nav scrolls and its FIXED footer + bottom groups remain reachable (`nav-h300-bottom.png`). Grouped section headers render (Diagnostics, Settings).
- **Voice sticky controls**: at 1024×430 (≈150% pressure) the three PRIMARY actions (Manual Talk, Start Always Listening, Stop/Cancel) stay visible at the top; only the transcript scrolls; Advanced diagnostics stays collapsed at the bottom (`voice-1024x430-small.png`). This is the user's "mic button scrolled away" pain, now screenshot-disproven.
- Expanding Advanced diagnostics does not move the primary controls (`voice-1024x768-diagnostics-open.png` + `VoiceTabLayoutE2eTest`).

## Not yet screenshot-verified (honest — remaining waves)
Full 6-resolution × 4-scale matrix for EVERY route; dialogs at 200%; Settings sticky-Save; chat composer-fixed layout; Planner/Finance at 10k rows; logs follow-tail; per-route scroll memory; focus auto-reveal in content. These are tracked in `progress.md` as the remaining B–O waves.
