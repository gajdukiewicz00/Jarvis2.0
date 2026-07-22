# Wave 2A — Smart-Home Devices Tab Redesign

Branch: `feat/complete-ui-ux-overhaul`
Module: `apps/desktop-javafx`
File: `src/main/kotlin/org/jarvis/desktop/ui/tabs/DevicesTab.kt` (visual + honesty + overflow only — no API/data/threading changes)
Test added: `src/test/kotlin/org/jarvis/desktop/e2e/smarthomedevices/SmartHomeDeviceHonestyE2eTest.kt`

## Summary

`DevicesTab` is the device list hosted by the `SMART_HOME` route (`features/smarthome/SmartHomeView.kt` composes `DevicesTab` + `IntentView` + `ScenesView`). It shipped with 6 emoji status glyphs, 13 inline `-fx-*`/hex style strings, and painted a hardcoded/mock seed catalog in a way that read as healthy. This wave migrates it to the shared shell design-system classes, makes per-device status honest, and removes the redundant inner scroll.

## 1. Emoji removed (6)

All user-facing emoji status glyphs stripped (text intent preserved):

| Glyph | Occurrences | Was | Now |
|-------|-------------|-----|-----|
| `✓` | 2 | `✓ Loaded N device(s)`, `✓ <dev>: <action>` | `Loaded N device(s)`, `<dev>: <action> sent` |
| `✗` | 3 | `✗ <error>` (load fail, action fail ×2) | plain error text |
| `⚠` | 1 | `⚠ <dev>: needs confirmation` | `<dev>: <action> needs confirmation` |

The `•` separator is a typographic character (also used by `HomeTab`/`SmartHomeStateFormatter`), not an emoji icon — kept.

## 2. Inline styles removed (13) → shared shell classes

Every `style = "-fx-..."` / hex assignment replaced. Grep for `-fx-`, `setStyle`, `#RRGGBB`, `style =` in the file now returns only the prose in the KDoc header.

| Removed inline style | Replacement class |
|----------------------|-------------------|
| page title `-fx-font-size:18px;bold` | `shell-page-title` |
| room header `-fx-font-size:16px;bold;padding` | `shell-section-title` |
| card title `-fx-font-size:14px;bold` | `shell-section-title` |
| card bg `#f6f8fb;radius;padding` | `shell-section-card` |
| status label bold + 6× coloured hex states (`#1565c0`,`#2e7d32`,`#c62828`,`#f9a825`) | `shell-status-pill` + tone classes (`shell-status-tone-{muted,info,success,warning,error}`) via `applyStatus()` |
| (new) refresh button | `shell-action-button` |
| (new) device action buttons | `shell-action-button`, LOCK/UNLOCK → `shell-action-button-danger` |

Tone is managed with a private `StatusTone` enum → tone-class map; `applyStatus(text, tone)` swaps the tone class on the reused top pill. Per-device pills get their tone at build time.

Note: the shell CSS ships tones `muted/info/success/warning/error` (no literal `…-tone-ready`); the task's "ready" maps to `success` (green), used only for a genuinely-connected device.

## 3. Honest status (the core fix)

**Reality of the shipped data:** the backend serves a hardcoded seed catalog (`SmartHomeDeviceCatalog` — Kitchen Light, Desk Lamp, Hall Thermostat, Front Door) dispatched via either a `mock` transport (local-only simulation) or the default `mqtt` fire-and-forget transport (`matchIfMissing=true`, no device ack). Neither confirms a physical device exists. Previously the tab showed a green `✓ Loaded N device(s)` and neutral cards, implying everything was fine.

New per-device classification (`classify()`, pure over the DTO — no data/API change) with a strict green rule:

| Condition (priority order) | Pill text | Tone | Green? |
|----------------------------|-----------|------|--------|
| state has a connectivity flag (`online`/`reachable`/`connected`/`available`) == `false` | `Offline • unreachable` | warning | no |
| provider blank or `unknown/none/unconfigured/n-a/null` | `Provider not configured` | muted | no |
| provider ∈ `mock,demo,simulated,simulator,sample,seed,fake,stub,test` | `Simulated • mock provider` | muted | no |
| real provider **and** a connectivity flag == `true` | `Connected • <provider>` | **success** | **yes** |
| real provider, no live confirmation (e.g. default `mqtt`/`hue` seed) | `Configured • <provider> (not confirmed live)` | info | no |

- **Success/green is reserved** for a real provider that reports the device live. The shipped seed devices set no connectivity flag, so under the default backend they render `Configured … (not confirmed live)` (info) or `Simulated` (muted) — **never green**. Connectivity keys are reachability flags only; functional state like `power`/`locked` is deliberately excluded so a lamp being on is not mistaken for "connected".
- **Top pill** de-greened: `Loaded N device(s)` now uses **info** tone (a neutral fetch fact), not success. Load/sending use info; a completed action uses success (true operation success); failures use error; confirmation-needed uses warning.
- **Wording corrected**: page subtitle now states "Devices are served from a built-in seed catalog. A device is marked Connected only when a real provider reports it live." No copy claims a mock/seed device is real or ready.

### States added
- **Empty state** — when the gateway returns `[]`: a `shell-section-card` titled "No devices discovered" with guidance to connect a provider and refresh (previously a bare "No smart-home devices registered yet." label).
- **Provider-not-configured banner** — when every loaded device classifies muted (all mock/unconfigured): a `shell-section-card` "No real smart-home provider connected — … built-in simulated catalog … not sent to physical hardware." This is the honest correction for the shipped default.

## 4. Overflow

- **Removed the redundant inner `ScrollPane`.** `tab.content` is now the plain `VBox`. `SmartHomeView` is itself a `ScrollPane` and already `unwrap`s the tab content into its own page scroll (`unwrap()` returns the VBox directly), so the list lives in the shell's single page scroll — no double scroll, no clipping.
- **Kept the grouped `VBox`, did not convert to `ListView`.** The containing `SmartHomeView` is a `ScrollPane`; nesting a virtualizing `ListView` inside it would fight virtualization and add a competing inner scrollbar (explicitly warned against). The room-grouped card `VBox` inside the page scroll is the correct fit for this small seed catalog and keeps the multi-section page (devices + intent + scenes) as one scroll.
- No fixed heights; all cards flow. Primary actions (Refresh + per-device buttons) stay reachable inside the page scroll.

## 5. Sensitive-action confirmation

Retained the existing owner-confirmation gate: LOCK/UNLOCK return `needsConfirmation` from the backend `SafetyPolicy`, and `confirmSecurityCriticalAction()` shows a modal `Dialog` before resubmitting with `confirm=true`. Additionally, LOCK/UNLOCK buttons now carry the `shell-action-button-danger` class so security-critical actions are visually distinct. Confirmation logic/threading unchanged.

## 6. Test added

`SmartHomeDeviceHonestyE2eTest` (E2eFx headless harness + `MockWebServer` fake gateway). Builds the real `DevicesTab`, serves a mock device + an offline device + one genuinely-live device, and asserts:
- the `Simulated` (mock) pill is muted and does **not** carry `shell-status-tone-success`;
- the `Offline` pill is warning and does **not** carry success;
- exactly **one** pill carries `shell-status-tone-success`, and it reads `Connected …` (the live device).

This is the guard for "a MOCK/offline device does NOT get a success/ready tone." (Not run here — lead builds centrally.)

## Compile / regression safety
- No API calls, DTO shape, read-model, or threading touched — only visual tree + status wording + the inner-scroll removal.
- Existing `SmartHomeDeviceListJourneyTest` invariants preserved: `tab.content` still non-null (a `VBox`; `E2eFx.allNodes` traverses it), `Loaded 1 device` substring retained, `Unable to load devices.` retained on error, action buttons keep their labels (`Toggle`, etc.).
- Headless smoke tests (`SmartHomeView(deadApiClient)` construction, snapshots, re-theme) unaffected — `unwrap` handles the `VBox` content; construction throws nothing (error path renders on the FX thread).
- Removed now-unused imports (`Insets`, `ScrollPane`, `HBox`); no CSS edited (all classes already themed in `css/shell.css`).
