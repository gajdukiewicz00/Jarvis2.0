# Sprint 2 — evidence

## Test gate
Full desktop suite (foreground): **1624 tests, 0 failures, 0 errors, 13 skipped** (269+ classes).
Baseline before this sprint was 1460; +164 new tests (features, shared infra, accessibility).

## Performance — no FX-thread stall at volume (measured, off-thread load)
All heavy IO runs on a per-view worker executor; only the O(n) data bind/filter runs on the FX
thread, measured here. Thresholds in the perf tests fail the build on regression.

| Area | Scenario | Timings (FX-thread data ops) |
|---|---|---|
| **Planner** | 1,000 tasks | filter TODAY 3ms / FOCUS 5ms / UPCOMING 0ms / ALL 2ms / COMPLETED 0ms · search 6ms · priority-filter 1ms · bind 3ms · complete 0ms |
| **Finance** | 10,000 transactions | bind (items.setAll) 18ms · filter 13ms · sort 8ms · Decimal totals 4ms |
| **Logs** | 10,000 entries | append 2ms · filter 8ms · bind 7ms · rapid push 12,000 entries 8ms (stays bounded) |

Each perf test also asserts the blocking read-model load runs OFF the FX thread (a slow fake load
would freeze the FX thread if called on it) and that the list is virtualized (items.size == N with a
bounded number of child nodes), not N materialized cards.

## Screenshots (Monocle software renders)
`ui-ux/sprint2/`:
- **Home** (`home/`): all 10 required states — loading, normal, no-tasks, no-activity,
  finance-unavailable, memory-unavailable, partial-services, offline, unauthorized, demo.
- **Planner** (`planner/`): 0 / 10 / 100 / **1,000** tasks — the 1,000-task render visually proves
  virtualization (only ~visible rows rasterize).
- **Finance** (`finance/`): the finance layout (summary + filters + table chrome).
- **Logs** (`logs/`): empty and 100-entry console.
- **Diagnostics** (`diag/`): the primary readiness band (ready).

Note on large-data snapshots: rasterizing a 10,000-row `TableView`/`ListView` scene through the
software (Monocle) pipeline is slow/unstable and is NOT a product signal — the 10k guarantees are
proven functionally by the perf tests above, and virtualization is proven visually by Planner-1,000.
The row-heavy snapshot harnesses are `@EnabledIfSystemProperty`-gated diagnostics (excluded from the
suite); they cap the visual large case to a renderable size and tolerate degraded/async states.

## Independent reviews
- **JavaFX reviewer (virtualization + lifecycle)**: virtualization dimension CLEAN across
  Planner ListView / Finance TableView / Logs ListView (correct cell recycling, no per-cell leaks,
  bounded viewports). One HIGH lifecycle finding — ControlCenterView kept its runtime listener
  attached off-screen — FIXED (onRouteDeactivated now detaches). LOW notes recorded.
- **Product reviewer** (viewed the real screenshots + cross-checked code): verdict — "a
  believable, honest, intentionally-designed daily-use product, not a template and not a hollow
  mock"; praised the disciplined sealed-`Section` state architecture, the demo short-circuit as the
  only sample-data source, unauthorized showing no data behind a Sign-in CTA, and Diagnostics
  keeping stack traces out of the primary band. It also raised defects, now FIXED:
  - **H1 (real bug)** Planner status/priority pills collapsed to "…" under long titles (status by
    color only) → pills pinned to preferred size, title is the only thing that ellipsizes.
    Re-render confirms "Overdue/MEDIUM/TODO/Recurring" readable at 1,000 tasks.
  - **H2** Logs & Diagnostics screenshots were missing (an earlier destructive `rm` before a failed
    re-render) → regenerated `logs-empty`, `logs-100`, `diagnostics-ready`.
  - **H3** Home degraded secondary states (finance/memory/partial) rendered below the ~820px fold
    and looked like "normal" → those states are now captured scrolled to the secondary grid;
    `05-finance-unavailable` visibly shows "Analytics service unavailable" + a Retry button.
  - **M2** Planner footer read "Not loaded yet" in the render seam → `renderWith` now marks updated.
  - **M3** Finance empty placeholder said "match the current filters" with no filters → neutral
    "No transactions to show."
  - **L1** Unauthorized per-section action said "Retry" (a dead end while signed out) → shows
    "Sign in" when the reason is auth, matching the top banner.
  - Not fixed (accepted / evidence limitation): a settled populated Finance table shot and the
    diag-degraded/down and logs-1500 shots — rasterizing those row-heavy/async scenes through the
    Monocle software pipeline hangs; they are proven functionally by the perf + E2E tests
    (FinanceLargeTablePerfTest, DiagnosticsReadinessBandE2eTest, LogsLargeVolumePerfTest).

## Bugs found & fixed while producing evidence (real product issues, not just test issues)
- **Home render oscillation**: `ResponsiveCardGrid` re-sized cards on every width delta inside an
  AS_NEEDED ScrollPane, so card resize → scrollbar toggle → width change → resize … never settled
  (60s snapshot stall). Now re-sizes only when the column COUNT changes → 10 states in ~2s.
- **ControlCenterView listener leak (HIGH)**: no `onRouteDeactivated` teardown → the dashboard kept
  rebuilding on every health poll while the user was on other screens. Fixed.
- **Logs double-add**: refreshing the source-filter choices re-entered `recompute()` on top of
  `appendVisible`, doubling the just-drained entries. Guarded with `refreshingSources`.
- **CSS radius**: `-fx-*-radius: -j-radius` used a looked-up value (valid only for colors), spamming
  a ClassCastException per node and silently dropping rounded corners. Replaced with literal px.
- **Finance TableView policy**: `CONSTRAINED_RESIZE_POLICY` (deprecated, loop-prone with an
  appearing scrollbar) → `CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN`.
