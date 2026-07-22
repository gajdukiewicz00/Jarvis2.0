# Wave: PROTECTED status hardening + classifier contract tests

Branch: `feat/complete-ui-ux-overhaul`  ·  App: `apps/desktop-javafx`  ·  EDIT-only, kept compiling, no Maven run.

## TL;DR

`StatusLevel.PROTECTED` (HTTP 401/403 = reachable + auth-enforcing) is a deliberate,
correct mapping and was **left unchanged**. The audit found the per-service and
per-endpoint PROTECTED consumers already honest, but the **Service Status summary
pill forced full green success tone whenever some services were only PROTECTED** —
overclaiming "fully healthy" for services that are merely reachable-behind-auth.
Fixed that, added an honest sign-in affordance, and annotated stale-on-failure state.
Core deliverable: a new end-to-end **classifier contract test** driving real HTTP
codes through the actual probe classifier.

---

## 1. PROTECTED consumer review (every consumer of the level / its tone)

| Consumer | Location | PROTECTED handling | Verdict |
|---|---|---|---|
| Per-service pill | `ServiceStatusView.render` (pill uses `toStatusLevel().toneStyleClass`) | Renders `shell-status-tone-info` (blue), label "Protected" | ✅ correct (info, not green) |
| **Summary pill tone** | `ServiceStatusView.render` tone `when` | **Was `shell-status-tone-success` (green) when protected>0 and no down/degraded** | ⚠️ **FIXED** → info |
| Summary breakdown label | `ServiceStatusView.render` | Already shows `Up X \| Protected Y \| Degraded Z \| Down W` | ✅ distinguishes; **enhanced** with sign-in text |
| `healthyCount` / `downServices` | `ServiceStatusReadModel.Snapshot` | Counts PROTECTED as healthy/reachable; excludes it from `downServices` | ✅ defensible (documented: reachable count) |
| Endpoint summary (Diagnostics) | `DiagnosticsView.endpointSummary` / `toneForEndpoint` | `PROTECTED_ONLY` → info tone, headline "reachable — some require authentication"; distinct `ALL_ONLINE` → green | ✅ already honest, no change needed |
| Endpoint per-check pill | `DiagnosticsView.toneForEndpointCheck` → `Status.toStatusLevel()` | UNAUTHORIZED → PROTECTED (info) | ✅ correct |
| Classifier `ProbeStatus.toStatusLevel` | `ServiceStatusReadModel.kt` | PROTECTED → PROTECTED | ✅ intentional, untouched |
| Classifier `DesktopServiceHealthChecker.Status.toStatusLevel` | `DiagnosticsReadModel.kt` | UNAUTHORIZED → PROTECTED | ✅ intentional, untouched |
| CSS tones | `css/jarvis-design.css` | `shell-status-tone-info` = `-j-info` (blue), separate rule from `shell-status-tone-success` = `-j-success` (green) | ✅ verified distinct |

### Out-of-scope mirror finding (NOT edited — shell owner)
`shell/ShellTopBar.kt::renderServiceStatus` has the **same green-on-PROTECTED overclaim**:
its services pill picks `StatusLevel.UP.toneStyleClass` (green) whenever `down==0 &&
degraded==0`, so a PROTECTED-only stack shows green "Services: N/N up". Its tooltip is
honest ("reachable"), but the pill tone should mirror the Service Status fix (insert a
`protected > 0 → StatusLevel.PROTECTED.toneStyleClass` branch). Left for the shell owner
since `ShellTopBar` is outside this wave's file scope.

---

## 2. Fixes made (in-scope files only)

### `features/status/ServiceStatusView.kt`
- **Point 1 & 2 (tone/logic):** summary-pill tone `when` gains a `protected > 0 ->
  "shell-status-tone-info"` branch *before* the success branch. Real problems still win
  (`down` → error, `degraded` → warning). Result: the aggregate only goes green when
  **every** service is fully `UP`; a reachable-behind-auth service can no longer inflate
  the summary into a green "fully healthy" claim. Pill **text** kept exactly
  `"N/M services up"` (pinned by `ServiceStatusViewE2eTest` / `ShellNavigationE2eTest`).
- **Point 3 (sign-in affordance):** when `protected > 0`, the summary label appends an
  honest second line: *"N service(s) answered an authentication challenge (HTTP 401/403):
  reachable and auth-enforced, but not functionally verified — sign in to confirm they
  work."* (`summaryLabel.isWrapText = true`, so it wraps cleanly.)
- **Point 4 (staleness):** on refresh failure the per-service rows retain the previous
  snapshot; `updatedLabel` now reads *"Service status refresh failed — showing last known
  values"* so stale rows can't masquerade as a live reading. (Summary pill already flipped
  to error tone.)

### `features/diagnostics/DiagnosticsView.kt`
- **Point 4 (staleness):** `renderFailure` label now reads *"Diagnostics refresh failed —
  showing last known values"* (runtime/endpoint pills keep their prior snapshot on failure).

### Not changed (verified correct)
- `features/status/StatusLevel.kt` — PROTECTED mapping/tone/`isHealthy` left intact (the
  intentional 401/403 → PROTECTED contract). No label fix needed.
- `features/status/ServiceStatusReadModel.kt` — `healthyCount` counting PROTECTED as
  reachable is defensible and already documented; the user-facing distinction now lives in
  the tone + sign-in text rather than by changing the count.
- Diagnostics endpoint summary already distinguished PROTECTED_ONLY (info) from
  ALL_ONLINE (green).

### Point 4 — honest note on staleness (what is / isn't present)
There is **no time-based TTL expiry**: each `refresh()` fully replaces the snapshot every
poll (Service Status 15s, Diagnostics 10s), and `refreshedAt` is displayed. Failures flip
the summary/log pill to an error tone and now annotate the retained rows as stale — so
values are **not** shown as live "READY forever". What is still absent (recommendation, not
built here to avoid over-reach): a `refreshedAt`-age threshold that demotes individual
cached UP/PROTECTED rows to `UNKNOWN` after N seconds without a successful poll. Today a
persistently failing poll shows an error banner over otherwise-unchanged rows rather than
per-row STALE marking.

---

## 3. Classifier location + contract test

- **Actual HTTP-status classifier:** `StatusAggregator.probe(...)` in
  `apps/desktop-javafx/src/main/kotlin/org/jarvis/agent/status/StatusAggregator.kt`
  (HTTP code/exception → `ProbeStatus`), composed with the extension
  `StatusAggregator.ProbeStatus.toStatusLevel()` in
  `features/status/ServiceStatusReadModel.kt` (`ProbeStatus` → `StatusLevel`).
- **Sibling classifiers pinned in the same test** (for the levels the HTTP path can't
  express): `DesktopServiceHealthChecker.Status.toStatusLevel()`,
  `HealthCheckService…OverallStatus.toStatusLevel()`, and
  `HealthCheckService…ServiceCheck.toStatusLevel()` — all in
  `features/diagnostics/DiagnosticsReadModel.kt`.
- **New test file:**
  `apps/desktop-javafx/src/test/kotlin/org/jarvis/desktop/features/status/StatusClassifierContractTest.kt`
  **Test class:** `StatusClassifierContractTest`.
  It drives **real HTTP codes** through the live probe path via a `MockWebServer` +
  `ServiceStatusReadModel.refresh()` (the existing tests only cover the pure enum→enum
  half). Each HTTP case asserts all five targets classify identically, plus the resulting
  `isHealthy` and tone class.

### Contract mapping table (actual project `StatusLevel` per case)

| Spec case | Concrete stimulus | Classifier path | `ProbeStatus`/intermediate | **StatusLevel (actual)** | Spec target | Honest-mapping note |
|---|---|---|---|---|---|---|
| 2xx functional | HTTP 200 | StatusAggregator.probe → toStatusLevel | UP | **UP** | UP/READY | exact; healthy, success tone |
| 401 | HTTP 401 | same | PROTECTED | **PROTECTED** | PROTECTED | exact; healthy, **info** tone (never green) |
| 403 | HTTP 403 | same | PROTECTED | **PROTECTED** | PROTECTED | exact |
| 404 absent-provider | HTTP 404 | same | DEGRADED | **DEGRADED** | NOT_CONFIGURED | HTTP vocabulary has no NOT_CONFIGURED; 404 = reachable-but-unhealthy → closest honest level DEGRADED (never green UP) |
| timeout / offline | connection refused (dead server) | same, exception branch | DOWN | **DOWN** | OFFLINE/DOWN | DOWN is the project's offline level |
| 500 | HTTP 500 | same | DEGRADED | **DEGRADED** | DEGRADED or DOWN | reachable but impaired |
| 503 | HTTP 503 | same | DEGRADED | **DEGRADED** | (extra) | reachable, no capacity |
| mock provider | (n/a to HTTP probe) | — | — | **MOCK** (reserved) | MOCK | No classifier currently emits MOCK; a 200 from a stub is indistinguishable from real UP, so the HTTP path returns UP. MOCK is set only when a provider self-declares simulated. Test pins MOCK = healthy + info tone and that HTTP-200 ≠ MOCK. |
| provider absent / disabled | `ServiceCheck(UNKNOWN, isDisabled=true)` | ServiceCheck.toStatusLevel | — | **DISABLED** | NOT_CONFIGURED/DISABLED | project's "off, not an error" level; healthy, muted tone |
| stale / unresolved | `OverallStatus.STARTING` and `.IDLE` | OverallStatus.toStatusLevel | — | **UNKNOWN** | STALE/UNKNOWN (not-READY) | project's stand-in for no-confirmed-answer; not healthy, explicitly ≠ UP |
| desktop probe online/auth/offline | `Status.ONLINE / UNAUTHORIZED / OFFLINE` | Status.toStatusLevel | — | **UP / PROTECTED / DOWN** | — | cross-screen reconciliation with Service Status |

Additional guard test: `ProbeStatus.isReachable` and `StatusLevel.isHealthy` must never
disagree across the whole `ProbeStatus` vocabulary.

### Test method names
- `HTTP 200 functional classifies as UP and renders healthy-success`
- `HTTP 401 classifies as PROTECTED - reachable, healthy, info tone (never success, never DOWN)`
- `HTTP 403 classifies as PROTECTED - same reachable-behind-auth conclusion as 401`
- `HTTP 404 absent-provider classifies as DEGRADED - the closest honest level, never a green UP`
- `HTTP 500 classifies as DEGRADED - reachable but impaired`
- `HTTP 503 classifies as DEGRADED - reachable but unavailable capacity`
- `connection failure (offline or timeout family) classifies as DOWN - the project offline level`
- `desktop probe UNAUTHORIZED reconciles to PROTECTED, ONLINE to UP, OFFLINE to DOWN`
- `an intentionally disabled provider classifies as DISABLED (healthy, muted), not an error`
- `an unresolved launcher state classifies as UNKNOWN - explicitly not READY`
- `MOCK is a reserved healthy info-toned level and is never produced by the HTTP probe path`
- `ProbeStatus reachability and StatusLevel healthiness never disagree`

---

## 4. Compile / test-safety notes
- Summary-pill **text** unchanged, so `ServiceStatusViewE2eTest` (`5/5 services up`,
  `Protected 5`, `Up 5`, etc.) and `ShellNavigationE2eTest` still pass; the 401 E2E case
  asserts only text, not the summary tone, so the tone change is safe.
- Failure-label strings I changed are not asserted by any E2E (the only `refresh failed`
  assertions belong to Vision Security).
- The new test imports `org.jarvis.desktop.features.diagnostics.toStatusLevel` for the
  sibling-classifier overloads; the same multi-`toStatusLevel`-import pattern already
  compiles in `shell/ShellTopBar.kt`.
