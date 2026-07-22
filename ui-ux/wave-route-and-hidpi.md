# Wave — authoritative route tree + real HiDPI verification

Branch `feat/complete-ui-ux-overhaul`. Two of the four sprint areas that needed real work
(not proxies / not presentational grouping).

## 1. Task-first route simplification (authoritative, not grouping)

**Before:** the sidebar listed all 25 `ShellRoute`s, and my earlier pass only *grouped* them
presentationally with a hardcoded `NAV_GROUPS` list in `ShellNavPane` — a second source of truth
that could (and did) drift from the registry and collide with route labels.

**Now:** the route registry itself is the single source of truth.

- `ShellRoute` gains an authoritative `section: NavSection` (task-first: Home / Assistant /
  Planner / Finance / Memory / Automation / Security / Diagnostics / Settings) and a computed
  `parent: ShellRoute?` / `isPrimary`.
- **19 primary** top-level destinations (down from 25). **6 secondary** near-duplicates are
  declared under a primary parent instead of cluttering the sidebar:

  | Secondary | Parent (primary) | Why it was a duplicate |
  |---|---|---|
  | `HOME` | `CONTROL_CENTER` | second landing/dashboard |
  | `VOICE_HELP` | `VOICE` | voice command cheat-sheet |
  | `FINANCE_REVIEW` | `FINANCE` | Finance's review inbox |
  | `INSIGHTS` | `ANALYTICS` | Analytics' insights view |
  | `SECURITY_SESSIONS` | `SECURITY` | Security's sessions & audit |
  | `AI` | `DIAGNOSTICS` | runtime detail under Diagnostics |

- **Reachability preserved (nothing deleted):** secondary routes stay fully navigable via the
  Ctrl+K command palette (`buildCommandPaletteEntries` still enumerates the full `visibleRoutes`)
  and via links from their parent screen; Service Status is also reachable from the top-bar pill.
  `ShellRoot` passes `visibleRoutes.filter { it.isPrimary }` to the sidebar only.
- Navigating to a secondary route highlights its **parent** in the sidebar, so "where am I" stays
  correct.
- `ShellNavPane` now groups whatever it is given by `route.section` in `NavSection` order — the
  hardcoded `NAV_GROUPS` map is deleted (DRY; also removes the header/label collision that had
  broken `ShellRootE2eTest`).

**Pinned by tests:**
- `ShellRouteRegistryTest` (5) — the exact secondary set + parents; parents are themselves primary
  (no secondary-under-secondary → nothing can become unreachable); 19 primary; the routes the shell
  navigates to directly (Control Center / Service Status / Settings / Diagnostics) stay primary.
- `ShellNavPaneStructureTest` (2) — the rendered sidebar has a button for every primary route,
  **no** button for any secondary route, and one section header per represented section.

## 2. Real HiDPI verification (actual scale factors, no proxies)

`ShellChromeSnapshotTest` renders the real nav + Voice chrome at genuine display scales: it lays
the UI out in the **logical** space a scaled display actually gives (`physical / scale`) and
snapshots through a `Scale(s)` transform, so the raster is the true physical pixel size. The
earlier "small window ≈ scale" proxy is replaced by the real constraint (bigger controls → less
logical room).

Evidence in `ui-ux/final/shell/scaling/{100,125,150,200}/` — 16 PNGs, nav + Voice, on 1024×768 and
1920×1080. Dimensions from the run confirm it is real, e.g. **200% on 1024×768 → logical 512×384,
raster 1024×768**.

| Scale | Logical (1024×768) | Nav | Voice |
|---|---|---|---|
| 100% | 1024×768 | all sections + fixed footer | primary controls fixed |
| 150% | 682×512 | scrolls; footer reachable | primary controls fixed |
| **200%** | **512×384** | **`scaling/200/nav-1024x768.png` — Home→Control Center (active), Assistant/Planner/Finance sections; scrollbar engaged; `Jarvis · local-first` footer still fixed & reachable; no `Home`/`Voice Commands` duplicates** | **`scaling/200/voice-1024x768.png` — Manual Talk / Start Always Listening / Stop-Cancel all visible in the fixed top; only transcript scrolls; Advanced diagnostics collapsed at bottom** |

Both worst cases (200%, the tightest logical space) are screenshot-proven: the nav's fixed footer
stays reachable and the Voice primary controls do not scroll away.

## Suite
Full desktop suite after both changes: **1460 tests, 0 failures, 0 errors, 8 skipped** (269 classes).
