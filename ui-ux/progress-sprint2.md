# Sprint 2 — daily use under volume (Home / Planner / Finance / Diagnostics+Logs / a11y)

Branch `feat/complete-ui-ux-overhaul`, off b8e1acb. Bounded sprint; all areas must be done + verified before reporting.

## Execution order (dependencies first)
1. **Explore** current Home/Planner/Finance/Diagnostics surfaces + read models + fixtures. — IN PROGRESS (4 parallel agents)
2. **Shared infra** (features depend on it): `AutoRevealFocusSupport` (#6), `RouteScrollMemory` (#7). — lead-owned.
3. **Feature areas** in parallel (non-overlapping dirs): Home (#1), Planner (#2), Finance (#3), Diagnostics+Logs (#4).
4. **Accessibility** pass (#5): keyboard walkthrough + `ui-ux/accessibility-report.md` + fix BLOCKER/HIGH/MEDIUM.
5. **Native Linux HiDPI smoke** (#8): document + execute where env allows.
6. **Verify**: full suite green (foreground); perf timings (1k tasks / 10k tx / 10k log lines); no FX stall; screenshots; independent JavaFX reviewer + Product reviewer.

## Status per area
| # | Area | Impl | Tests | Evidence | Done |
|---|---|---|---|---|---|
| 1 | Home daily dashboard (10 states, real read models, fixtures, screenshots) | ⬜ | ⬜ | ⬜ | ⬜ |
| 2 | Planner large-data (virtualized, 5 views, interactions, 1k perf) | ⬜ | ⬜ | ⬜ | ⬜ |
| 3 | Finance large-table (virtualized, column priorities, review dialog, 10k perf) | ⬜ | ⬜ | ⬜ | ⬜ |
| 4 | Diagnostics primary/advanced + Logs (follow-tail, filters, sanitized export, 10k) | ⬜ | ⬜ | ⬜ | ⬜ |
| 5 | Accessibility (keyboard walkthrough + report + fixes) | ⬜ | ⬜ | ⬜ | ⬜ |
| 6 | AutoRevealFocusSupport (shared) | ⬜ | ⬜ | ⬜ | ⬜ |
| 7 | RouteScrollMemory (bounded, wired into ShellRoot) | ⬜ | ⬜ | ⬜ | ⬜ |
| 8 | Native Linux HiDPI smoke (documented + executed where possible) | ⬜ | ⬜ | ⬜ | ⬜ |

## Test gate (must all pass before report)
1. full desktop suite green (foreground) · 2. Home screenshots exist · 3. Planner 1,000 tasks · 4. Finance 10,000 tx · 5. Logs 10,000 lines · 6. no FX-thread block · 7. a11y report exists · 8. keyboard walkthrough completes · 9. focus auto-reveal works · 10. route scroll-memory works · 11. native Linux scaling smoke documented · 12. independent JavaFX reviewer (virtualization + lifecycle) · 13. independent Product reviewer (real screenshots).

## Hard constraints (carried from prior sprints)
- Keep `test1111` demo user (isolate to demo, never seeded in prod).
- No fake data outside demo mode; no hardcoded READY; no blank sections.
- No FX-thread blocking — all IO on worker executors; dispose removes listeners.
- Don't reopen Settings/chat-scroll/PROTECTED/route-registry unless a regression requires it.
- Background maven is reaped ~165 classes → run full suite FOREGROUND (`timeout 590 mvn -pl apps/desktop-javafx -o -Dspotless.check.skip=true test`).
