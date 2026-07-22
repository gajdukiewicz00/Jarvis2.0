# Scroll / overflow / reachability report

Architecture finding: the app shell is **already** built as independent scroll regions — `ShellRoot` is a `BorderPane` (`top` = fixed top bar, `left` = nav, `center` = content), and `ShellRoot` wraps every routed screen in a page-level `ScrollPane` (`isFitToWidth = true`, `hbarPolicy = NEVER`, `vbarPolicy = AS_NEEDED`), skipping views that are already ScrollPanes. So content scrolls independently and the top bar stays put. The gaps were: (a) the **nav pane didn't scroll**, and (b) **VoiceTab put its primary controls inside the page scroll** so they slid off. Both fixed this wave.

| Screen / region | Vertical overflow | Horizontal | Nav/menu overflow | Hidden actions | Fix |
|---|---|---|---|---|---|
| App shell content | handled (page ScrollPane AS_NEEDED, fitToWidth) | NEVER (no h-scroll) | — | — | already correct — unchanged |
| **Left navigation** | **was BROKEN — flat VBox of 25 items, no scroll → lower items + footer unreachable when small/scaled** | none | **FIXED** | footer was pushable off | **rewrote ShellNavPane: scrollable grouped items region (Vgrow, AS_NEEDED) + FIXED footer; active route auto-scrolled into view; grouped into task-first sections** |
| **VoiceTab** | **was BROKEN — whole tab in page scroll, primary mic/Manual-Talk/Stop scrolled off when transcript/diagnostics grew** | none | — | **mic button** | **agent: primary controls in a FIXED top region; only transcript scrolls; diagnostics in a collapsed disclosure (never pushes controls)** |
| Feature views (Planner/Finance/Memory/Analytics/…) | page ScrollPane handles growth | tables/lists virtualize (ListView/TableView — not double-wrapped) | — | — | already conformant (verified prior wave) |
| Tables (Finance/Diagnostics/Sessions) | virtualized rows (own scroll) | essential columns kept; no extra ScrollPane wrapper | — | — | no double scrollbar |
| Dialogs / confirmations | (deeper wave) | — | — | risk at 200% | tracked — max-height-vs-screen + scrollable body is a follow-up wave |

## Nested-scroll policy (documented)
Nested scroll is used ONLY where a child is inherently scrollable: TableView/ListView/TreeView (virtualized — never wrapped in an extra ScrollPane), TextArea, the VoiceTab transcript region, log viewers. The page ScrollPane + these are the only two levels; no card-in-list-in-field traps introduced.

## Still open (deeper waves, honestly tracked in progress.md)
Dialog max-height/scroll at 200%, settings sticky Save footer, chat composer-fixed layout, per-route scroll-position memory, focus-auto-reveal in content (nav has it), and the full responsive/HiDPI screenshot matrix.
