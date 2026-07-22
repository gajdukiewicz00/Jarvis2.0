# Wave 2B — Dead UI Removal

Branch: `feat/complete-ui-ux-overhaul`
Module: `apps/desktop-javafx`
Method: prove-unused by `grep -rn '<ClassName>' src/main --include=*.kt` (excluding each file's own definition). A class is only "dead" when no **live route / view / factory** in `src/main` references it (KDoc/prose comment mentions do not count as compile references).

## Summary

| Candidate | File | src/main refs | Verdict |
|-----------|------|---------------|---------|
| HomeTab | `ui/tabs/HomeTab.kt` | 2 KDoc-comment mentions only | **DELETED** |
| AnalyticsTab | `ui/tabs/AnalyticsTab.kt` | none (own def only) | **DELETED** |
| SettingsTab | `ui/tabs/SettingsTab.kt` | none (own def + self ref) | **DELETED** |
| SettingsDialog | `view/SettingsDialog.kt` | none (own def only) | **DELETED** |
| LifeTab | `ui/tabs/LifeTab.kt` | constructed by `LifeView` (src/main) | **KEPT** — live src/main reference |
| LifeView | `features/life/LifeView.kt` | KDoc comment only, but a feature `*View.kt` | **KEPT** — safety guard |
| AutomationsView | `features/smarthome/AutomationsView.kt` | KDoc comment only, but a feature `*View.kt` | **KEPT** — safety guard |
| DeviceStateHistoryView | `features/smarthome/DeviceStateHistoryView.kt` | KDoc comment only, but a feature `*View.kt` | **KEPT** — safety guard |

## Deleted files

### Main (`src/main`)
1. `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/ui/tabs/HomeTab.kt`
2. `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/ui/tabs/AnalyticsTab.kt`
3. `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/ui/tabs/SettingsTab.kt`
4. `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/view/SettingsDialog.kt`

### Orphaned tests (`src/test`) — each dedicated to a single deleted tab, constructed only via the shared `E2eFx` harness (no live class touched)
5. `.../e2e/tabs/HomeTabE2eTest.kt`
6. `.../e2e/tabs/HomeTabMoreE2eTest.kt`
7. `.../e2e/tabs/AnalyticsTabE2eTest.kt`
8. `.../e2e/tabs/AnalyticsTabMoreE2eTest.kt`
9. `.../e2e/settingstab/SettingsTabCheckServicesTest.kt`
10. `.../e2e/settingstab/SettingsTabHeadlessTest.kt`

## Per-candidate detail

### HomeTab — DELETED
- **Referenced?** Only in two doc-comment prose lines: `service/VoiceControlService.kt:20` and `model/VoiceRuntimeState.kt:8` ("Consumed by HomeTab…"). Neither is an `import` or constructor — no compile dependency. The live Home surface is `features/home/HomeView.kt` (unrelated).
- **Tests removed:** `HomeTabE2eTest.kt`, `HomeTabMoreE2eTest.kt` (both dedicated, construct `HomeTab(monitor, …)` only).
- **CSS:** none — HomeTab uses inline `-fx-*` styles only, no styleClass.
- **Imports to clean:** none — no `src/main` file imports HomeTab.
- **Note:** the two prose comments left in `VoiceControlService.kt` / `VoiceRuntimeState.kt` now name a non-existent class (minor comment rot). Left untouched deliberately — those are live service/model files outside this wave's edit scope, and the mentions are harmless historical prose.

### AnalyticsTab — DELETED
- **Referenced?** No — grep found only its own class definition. The live Analytics surface is `features/analytics/AnalyticsView.kt` (LIVE, kept; `ANALYTICS` route → `AnalyticsView`).
- **Tests removed:** `AnalyticsTabE2eTest.kt`, `AnalyticsTabMoreE2eTest.kt` (dedicated).
- **CSS:** none (inline styles only).
- **Imports to clean:** none.

### SettingsTab — DELETED
- **Referenced?** No — only its own def plus an internal self-reference (`SettingsTab::class.java`). The live Settings surface is `features/settings/SettingsView.kt`.
- **Tests removed:** `SettingsTabCheckServicesTest.kt`, `SettingsTabHeadlessTest.kt` (dedicated; the latter references `SettingsTab.LanguageOption`, an inner type that dies with the file).
- **CSS:** none (inline styles only).
- **Imports to clean:** none.

### SettingsDialog — DELETED
- **Referenced?** No — grep (case-insensitive, whole module incl. `.fxml`) found only its own class definition. Nothing constructs it. `LoginView.fxml` binds `LoginController`, not this dialog.
- **Tests removed:** none existed.
- **CSS:** none (no styleClass).
- **Imports to clean:** none. Its package dir `view/` is now empty (harmless for Kotlin).

### LifeTab — KEPT (named primary target, but not dead)
- **Referenced?** YES, in `src/main`: `features/life/LifeView.kt` imports it, constructs `LifeTab(apiClient)`, reads `.tab.content`, and calls `.refresh()`.
- Per process step 1 ("referenced by any live route/view/factory in src/main → DO NOT delete"), LifeTab cannot be removed while `LifeView.kt` exists. Deleting it would break `LifeView` compilation.
- Recommendation: delete together with `LifeView` in a follow-up owned by the feature/nav stream.

### LifeView — KEPT (proven unmounted, blocked by safety guard)
- **Referenced?** In `src/main` only a KDoc comment in `features/life/LifeMapView.kt:24`. It is `@Deprecated("Replaced by LifeMapView; kept for dev parity only.")` and NOT routed — `LIFE` route → `LifeMapView` (asserted by `ShellRouteWiringTest`).
- **Why kept:** it is a feature `*View.kt` file, which the wave's SAFETY rule says "do not touch". Also test-entangled: `FeatureViewReThemeConstructionTest.kt` (a **shared** headless smoke test) imports and constructs `LifeView` alongside 4 LIVE views (`AnalyticsView`, `PcControlView`, `SmartHomeView`, `InsightsView`), so deletion would require editing that shared test. (`ShellRouteWiringTest.kt` references "LifeView" only as a string literal against `ShellRoot.kt` source — no compile dependency. `LifeViewE2eTest.kt` is dedicated.)
- **Recommendation for lead:** if removed, also (a) delete `LifeTab.kt` + its tests (`LifeTabE2eTest`, `LifeTabMoreE2eTest`, `LifeViewE2eTest`), (b) drop the `LifeView` import + `assertNotNull(LifeView(deadApiClient))` line from `FeatureViewReThemeConstructionTest.kt`, (c) `ShellRouteWiringTest.kt` can stay as-is, and (d) the orphaned `.shell-life-view` CSS blocks (`css/stark-lab.css` ~L103-255, `css/shell.css:188`) become removable.

### AutomationsView — KEPT (proven unmounted, blocked by safety guard)
- **Referenced?** In `src/main` only a KDoc comment in `DeviceStateHistoryView.kt:27`. NOT mounted — `SmartHomeView` composes only `DevicesTab` + `IntentView` + `ScenesView`.
- **Why kept:** feature `*View.kt` file (SAFETY guard). Its `AutomationsReadModel` is used by nothing else (would become orphaned too). Dedicated test `AutomationsViewE2eTest.kt` exists.
- **Recommendation:** if the lead removes it, also delete `AutomationsReadModel.kt` and `AutomationsViewE2eTest.kt`.

### DeviceStateHistoryView — KEPT (proven unmounted, blocked by safety guard)
- **Referenced?** In `src/main` only its own def + internal `DeviceStateHistoryReadModel` usage. NOT mounted by `SmartHomeView`.
- **Why kept:** feature `*View.kt` file (SAFETY guard). Its `DeviceStateHistoryReadModel` is used by nothing else. Dedicated test `DeviceStateHistoryJourneyTest.kt` exists.
- **Recommendation:** if removed, also delete `DeviceStateHistoryReadModel.kt` and `DeviceStateHistoryJourneyTest.kt`.

## Routes / factories (process step 3 & 4)
- The four deleted files are pre-`ShellRoute` `TabPane`-era tabs / a standalone dialog. **No** `ShellRoute` entry, navigator branch, or factory `when`-branch constructs them — nothing to update. Live routes (`HOME`→`HomeView`, `ANALYTICS`→`AnalyticsView`, `SETTINGS`→`SettingsView`, `LIFE`→`LifeMapView`, `SMART_HOME`→`SmartHomeView`) all point at LIVE feature views and were left untouched.

## Compile safety
- No `src/main` compile reference to any deleted class remains (only harmless doc-comment prose in `VoiceControlService.kt` / `VoiceRuntimeState.kt`).
- All `src/test` references to deleted classes lived exclusively in the 6 deleted dedicated test files.
- Empty dirs left behind (`view/`, `e2e/settingstab/`) do not affect Kotlin compilation.
- No files owned by other agents were touched (`VoiceTab`, `DevicesTab`, `PcControlTab`, `ShellNavPane`, `ShellRoot`, feature `*View.kt`).
