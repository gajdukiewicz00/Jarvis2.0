# Screen Inventory — desktop-javafx (baseline UX audit)

Branch: `feat/complete-ui-ux-overhaul`
Source of truth: Kotlin views under `apps/desktop-javafx/src/main/kotlin/org/jarvis/desktop/` (screens are Kotlin, not FXML).
Method: read the shell router (`shell/ShellRoot.kt`), every routed view, the embedded legacy `ui/tabs/*Tab.kt`, overlays, and dialogs. Read-only; nothing modified.

## How to read this

- The shell is a single flat nav of **25 routes** (`shell/ShellRoute.kt`) rendered by `ShellRoot.routeView()` (`shell/ShellRoot.kt:225-279`).
- "Backing client/data source" = the concrete `apiClient` endpoint(s) or local service the screen actually calls.
- "Status-badge honesty" is graded against the shell's own honesty vocabulary: `features/status/StatusLevel.kt` (9 levels, 401/403 = `PROTECTED`/reachable) and `features/controlcenter/FeatureMaturity.kt` (READY/BETA/MOCK/EXPERIMENTAL/UNAVAILABLE).
- `ApiClient` (`api/ApiClient.kt`) is **fully blocking** (`HttpURLConnection`, 10s connect + 10s read timeout, lines 23-24). "Threading OK" means the screen dispatches it on a worker (`Executors`/`Thread`) + `Platform.runLater`; "FX-THREAD BLOCK" means it does not.

---

## A. Navigable routes (top-level screens)

| # | Screen | Kotlin file | Primary user task | Backing client / data source | Current problems | Empty state? | Error state? | Status-badge honesty |
|---|--------|-------------|-------------------|------------------------------|------------------|:---:|:---:|----------------------|
| 1 | **Control Center** (landing) | `features/controlcenter/ControlCenterView.kt` | Landing dashboard + full feature index + system status | Overall badge + "14B Brain" card are LIVE (`ServiceStatusReadModel`, `AiReadModel`, dispatched on worker `:74-87`). The **8-card "System Status" grid is static hardcoded** (`SERVICES` `:399-408`, rendered `:266-283`) | 37 inline `-fx-` styles, 6 `ACCENT_*` hex consts (`:362-367`); emoji section headers (`:153,154,157,158,309`); internal ops scripts shown to users ("Run These" `:443-449`); fixed tile widths 248/262 (`:215,279`) | N/A (dashboard) | Overall badge shows "ALL CORE SYSTEMS DOWN"/partial (`:95-96`) | **MIXED — BLOCKER.** Overall badge + Brain card honest; the 8 static cards render `State.READY` with claims ("pgvector recall proven end-to-end", "TTS (Piper) real WAV") **regardless of real health** |
| 2 | **Home** | `features/home/HomeView.kt` | At-a-glance runtime/voice/desktop status + quick nav | No apiClient; `DesktopRuntimeMonitor` + `AppConfig` listeners (`:63-68`) | Second landing screen competing with Control Center (IA duplication) | Y `:278-285` | Y `:346-349` | Honest — pills from `ConnectionState` via `toneFor()` (`:392-401`) |
| 3 | **Brain / AI Chat** | `features/brain/BrainChatView.kt` (+ `BrainChatReadModel.kt`) | Chat with local Qwen3-14B | Real: `apiClient.post("/llm/chat", …, 120000)` (`ReadModel:35`) | Ad-hoc pills (not `StatusLevel`); mixed RU/EN copy (`:146,187`) | Y `:183-193` | Y `:139-149` | Honest ("Ready"/"Error" set from real outcome) but bypasses `StatusLevel` |
| 4 | **Voice Commands** catalog | `features/voice/VoiceHelpView.kt` (+ `VoiceHelpReadModel.kt`) | Browse live spoken-command catalog | Real: `apiClient.get("/voice/help")` (`ReadModel:30`) | Mixed RU/EN (`:134`); title mixes languages (`:73`) | Y `:116-120,164-174` | Y `:129-135` | Honest, threaded; bypasses `StatusLevel` |
| 5 | **Voice Control** | `features/voice/VoiceView.kt` → **wraps legacy `ui/tabs/VoiceTab.kt`** (`VoiceView.kt:30`) | Mic push-to-talk, wake word, STT/TTS diagnostics | WebSocket (`VoiceWebSocketClient`) + `OkHttpWakeSidecarClient`; **injected `apiClient` is a dead param** (`VoiceTab.kt:80`) | 2001-line legacy tab shown verbatim; 21 emoji, 38 inline styles; fixed-px combos/buttons (`:410,448,509,531`); `VoiceStatusRow` (`StatusLevel`-honest) bolted on top | partial (idle states) | Y | `VoiceStatusRow` honest (`StatusLevel`); legacy body sets raw "Connected"/"Disconnected" (`VoiceTab:278,280`) |
| 6 | **Memory** | `features/memory/MemoryView.kt` (+ `MemoryReadModel.kt`, `MemoryDialogs.kt`) | Semantic search + browse/edit/forget/pin/export notes | Real: `POST /memory/search/unified`, `GET/PUT/DELETE /memory/notes/*` (`ReadModel:83-279`) | Non-wrapping toolbars clip under `hbarPolicy=NEVER` (`:182-210`); raw scope/source enums shown (`:351,367`); "pgvector" jargon (`:69`); local file I/O on FX thread (`:699,713`); mixed RU/EN (`:74,274`) | Y `:304` | Y `:269-275` | Honest — pill from real op state (`:253-273`) |
| 7 | **Finance** | `features/finance/FinanceView.kt` (+ `FinanceReadModel.kt`) | Parse bank notification, list transactions, log expense | Real: `GET/POST /life/finance/expenses`, `POST /life/finance/parse-notification` (`ReadModel:48-96`) | Hardcoded "RUB"/"uncategorized" (`:159,160`); mixed RU/EN placeholder (`:43`) | Y `:218` | Y `:197-202` | Honest — pill Working→Ready→Unavailable (`:185-201`) |
| 8 | **Planner** | `features/planner/PlannerView.kt` (+ `PlannerReadModel.kt`, `PlannerPatchClient.kt`) | Tasks CRUD, plan mode, focus/evening/weekly briefs | Real: `POST /tools/todo/*`, `GET /planner/*`; PATCH via separate `HttpClient` (`PlannerPatchClient:39-57`) | **6 raw `/api/v1/...` paths printed as section subtitles** (`:166,180,194,206,221`); raw status/priority enums (`:639`); top pill reads "Ready" while briefs failed (`:272` vs `:611`); mixed RU/EN | Y `:622` | Y `:277-289` | Mostly honest but **overstates** aggregate "Ready" |
| 9 | **Life** (Life Map) | `features/life/LifeMapView.kt` → `lifemap/LifeMapPanel.kt` + `features/life/LifeMapProviders.kt` | Unified life map (sleep/finance/tasks/home/health/memory) | Real: `LifeMapClient` + planner + memory `/memory/recent` (`Providers:30-73`) | **"Refresh" button blocks FX thread** (`LifeMapPanel.kt:88-89`→`refreshAll():136-148`); DEGRADED strings leak service names (`Panel:157,182`) | Y `:92,124,255` | Y (DEGRADED placeholders) | Honest — DEGRADED/"Phase 12" labeled truthfully |
| 10 | **Analytics** | `features/analytics/AnalyticsView.kt` (+ `AnalyticsReadModel.kt`) | Expense charts (bar/pie/line) | Real: `GET /analytics/expenses/by-month|by-category|trend` (`ReadModel:51-68`) | Endpoint path printed as card label (`:161`); mixed RU/EN (`:214`) | Y `:201,225,247` | Y `:211-215` | Honest per-card; overall "Ready" if ANY endpoint up (`:181-183`) |
| 11 | **Insights** | `features/insights/InsightsView.kt` (+ `InsightsReadModel.kt`) | Day-score / forecast / report | Real: `GET /analytics/insights[/day-score|/forecast|/report]` (`ReadModel:33-41`) | Endpoint paths as labels (`:168`); raw severity enums INFO/WARN/ERROR (`:267,285`); mixed RU/EN (`:152`) | Y `:261,340,349` | Y `:149-153` | Honest per-section; overall "Ready" if anyUp (`:126-128`) |
| 12 | **Smart Home** | `features/smarthome/SmartHomeView.kt` → **wraps legacy `ui/tabs/DevicesTab.kt`** + `IntentView` + `ScenesView` (`:21,25-26`) | Device list + actions, NL intent, scenes | Real: `GET /smarthome/devices`, `POST /smarthome/devices/{id}/action` (`DevicesTab:71`, `SmartHomeActionReadModel:34-48`) | Legacy DevicesTab: inline hex styles + ✓✗⚠ glyphs; raw `provider` shown (`:120`); **`AutomationsView` + `DeviceStateHistoryView` built but NOT mounted** | Y `DevicesTab:95` | Y `DevicesTab:80-83` | Honest text status; security actions confirm-gated (`:166-171`) |
| 13 | **PC Control** | `features/pccontrol/PcControlView.kt` → **wraps legacy `ui/tabs/PcControlTab.kt`** (`:13`) | Local desktop control (volume/media/apps/windows) + "Send to Orchestrator" | Local `SystemControlService` (pactl/xdotool); only "Send" hits `apiClient.post("/orchestrator/execute")` (`PcControlTab:242`) | **`/orchestrator/execute` runs on FX thread → up to ~10-20s freeze** (`:242`, handler `:238-249`); 36 emoji as icons; local process probes on FX thread (`:40,80-82`) | partial `:296-301` | Y `:268-270` | Honest (dependency-probe driven, `:289-311`) — but tagged READY despite freeze bug |
| 14 | **Vision Security** | `features/vision/VisionSecurityView.kt` (+ `VisionSecurityReadModel.kt`) | Owner face verification, monitoring, incidents, CV export | Real: `apiClient` on `/vision-security/*` (`ReadModel:83-137`, 30s timeout) | **Bypasses `StatusLevel`** (ad-hoc string→tone `:570-582`, no PROTECTED); stale pills kept on refresh failure (`:424-431`); raw states shown (`:307,455`) | Y `:346-354` | Y `:424-431` | Honest-ish but inconsistent with canonical model |
| 15 | **Proactive** | `features/proactive/ProactiveView.kt` (+ `ProactiveReadModel.kt`) | Recent proactive observations | Real: `/proactive/observations|state|recent` (`ReadModel:32-39`) | mixed RU/EN (`:131`) | Y `:108-109` | Y `:115-134` | Honest & careful — 404-across-all → "Partial, runs host-side" (`:119-125`) |
| 16 | **Security / Privacy** | `features/security/SecurityView.kt` (+ `SecurityReadModel.kt`) | Toggle host privacy mode | Real: `/security/auth/privacy[/on|/off]` (`ReadModel:25-29`) | malformed body → shows "OFF" (`ReadModel:31-33`); 403 → error not PROTECTED; **hardcoded Russian** (`:120`) | N/A (toggle) | Y `:116-127` | Mostly honest — ON/OFF from parsed flag |
| 17 | **Security Sessions & Audit** | `features/security/SecuritySessionsView.kt` (+ `SecuritySessionsReadModel.kt`) | OWNER-only: revoke sessions, review audit trail | Real: `/security/auth/audit|revoke|revoke-all|revoke-current` (`ReadModel:45-100`) | raw `eventType` enum as card title (`:292`); **hardcoded Russian** (`:174`) | Y `:280-281` | Y `:152-175` | Honest — 403 → "Forbidden" with role guidance (`:169-175`) |
| 18 | **Agent Swarm** | `features/agentswarm/AgentSwarmView.kt` (+ `AgentSwarmReadModel.kt`) | Dry-run / approval-gated multi-role swarm + report | Real: `/agents/roles|tasks|swarm|.../approve|reject|artifacts` (`ReadModel:79-165`) | raw role + task-status enums shown (`:113,314`); developer strings ("dryRun=false…", raw `swarmId`) (`:205,222`) | Y `:96-97,277-300` | Y `:256-261` | Honest — pills from real outcome |
| 19 | **Media Jobs** | `features/media/MediaJobsView.kt` (+ `MediaJobsReadModel.kt`, `MediaRawHttp.kt`, `MediaJobCreateForm.kt`) | Submit async media jobs, track, download | Real: `/media/jobs|status|probe` + raw-HTTP 202 POSTs (`ReadModel:83-165`) | raw `job.type`/status enums + technical artifact strings (`:341,391`) | Y `:66,329-331` | Y `:132,217-222` | **Honest MOCK** — `modeBadge` shows MOCK/REAL/MIXED with warning tone (`:43,160-169`); does not fake data |
| 20 | **Finance Review Inbox** | `features/finance/FinanceReviewView.kt` (+ `FinanceReviewReadModel.kt`) | Approve/reject/edit draft transactions | Real: `/life/finance/import-csv-notifications`, `/review-inbox*` (`ReadModel:75-145`) + in-memory queue (disclosed `:42-43`) | internal marker "(FINANCE-REVIEW)" shown (`:64`); raw confidence enums HIGH/MED/LOW (`:207-211`) | Y `:190,337` | Y `:175-180,323-327` | Honest |
| 21 | **Sync / Pairing** | `features/sync/SyncPairingView.kt` (+ `SyncReadModel.kt`) | Android companion pairing status | Real: `/sync/pairing/status` (`ReadModel:22`) | subtitle asserts unverified infra "NodePort 30095 is open" (`:42`); mixed RU/EN (`:129`) | N/A | Y `:126-132` | **Honest — does NOT fake pairing**; reports Unavailable (`ReadModel:26-31`) |
| 22 | **Diagnostics** | `features/diagnostics/DiagnosticsView.kt` (+ `DiagnosticsReadModel.kt`) | Launcher/runtime vs endpoint health + masked logs | Real: `HealthCheckService` + `DesktopServiceHealthChecker` + log tails (`ReadModel:64-176`) | raw enums on pills ("Runtime READY", "UNAUTHORIZED", `:337,461,725`); stale sections on failure (`:320-325`) | Y `:389,418,448,504` | Y `:320-325` | **Honest reference** — 401/403 → PROTECTED w/ caveat (`ReadModel:228-244`) |
| 23 | **AI Runtime** | `features/ai/AiView.kt` (+ `AiReadModel.kt`) | Monitor + start/stop/restart local AI stack | Real: own `HttpClient` → `/llm/runtime`,`/llm/health` (`ReadModel:251-291`); lifecycle via `scripts/ai-*.sh` | hardcoded local URLs (`ReadModel:21,26`); raw lifecycle strings shown ("WARMING_UP", `AiView:478`); embedding availability inferred from LLM (`ReadModel:443`) | N/A | Y `:372-379` | **Honest** — GPU single-source `toStatusLevel()`; 403 → auth caveat (`ReadModel:398-402`) |
| 24 | **Service Status** | `features/status/ServiceStatusView.kt` (+ `ServiceStatusReadModel.kt`) | Per-service health + copy repair/update/rollback command | Real: `StatusAggregator` probes 5 actuator endpoints (`StatusAggregator:107-113`) | **raw microservice ids shown** ("backend-api-gateway", "llm-service"…, `:239`); internal ops scripts shown (`:271-273`); stale rows on failure (`:181-187`) | Y `:227-231` | Y `:181-187` | **Honest reference** — pill+tone from `toStatusLevel()`; PROTECTED preserved (`:243-252`) |
| 25 | **Settings** | `features/settings/SettingsView.kt` | Endpoint policy, locale, theme, service checks, session | Real: `DesktopServiceHealthChecker(apiClient)` (`:38,412-415`); `AppConfig`; `TokenManager` | raw status enum on pill ("ONLINE"/"UNAUTHORIZED"/"OFFLINE", `:530`) | Y-ish `:76-77` | Y `:387-399,424-434` | Honest — summary pill from real counts (`:501-511`) |

---

## B. Live embedded sub-screens (rendered inside a routed screen)

| Screen | Kotlin file | Host route | Primary task | Backing source | Problems | Empty | Error | Honesty |
|--------|-------------|-----------|--------------|----------------|---------|:---:|:---:|--------|
| Smart Home ▸ Intent | `features/smarthome/IntentView.kt` | Smart Home | NL command → resolve → execute | `/smarthome/intent` + action model | raw resolution.status shown (`:115-119`) | Y `:87` | Y `:123-126` | Honest; execute disabled until executable |
| Smart Home ▸ Scenes | `features/smarthome/ScenesView.kt` | Smart Home | List/create/activate/delete scenes | `/smarthome/scenes*` (`:*`) | raw action enums in combo (`:43-46,249`); internal path in subtitle (`:57`) | Y `:130` | Y `:108-111` | Honest |

---

## C. Overlays, chrome & dialogs

| Surface | Kotlin file | Purpose | Notes | Honesty / state |
|---------|-------------|---------|-------|-----------------|
| Login | `controller/LoginController.kt` | Login / register → shell | Own `HttpClient` **without connect timeout** (`:28`); **all error copy is Russian** (`:61,145,146,150,195`); network on `Thread{}` (OK) | Validation + formatted errors `:104-116,221-229` |
| Onboarding wizard | `onboarding/OnboardingWizardView.kt` | First-run 4-step wizard (scrim + card) | **Clean reference** — CSS classes, no network, no emoji, back/next/skip all wired (`:62-69`) | N/A |
| Command palette | `palette/CommandPaletteOverlay.kt` | Ctrl+K searchable route/action launcher | **Clean reference** — CSS classes, empty-state "No matches" (`:42`), keyboard nav | N/A |
| Shell top bar | `shell/ShellTopBar.kt` | Route title, backend + services status pills, panic, endpoint, profile | **Honest reference** — tones via `StatusLevel`; panic on worker (`:164-177`); pushed status (never polls) | Exposes raw endpoint URL (`:105`) + raw service names/enum in tooltip (`:147`) |
| Shell nav pane | `shell/ShellNavPane.kt` | Left nav list of visible routes | Flat 25-item list, no grouping | — |
| System tray | `tray/DesktopTrayIcon.kt` | Tray menu | — | — |
| Memory dialogs | `features/memory/MemoryDialogs.kt` | Edit / Why / Scope / Forget | Surfaces raw source/privacy/scope strings (`:54-59`) | — |
| Finance Review edit dialog | in `FinanceReviewView.kt:241` | Edit draft transaction | — | — |
| Planner edit / delete dialogs | in `PlannerView.kt:386,498` | Edit / confirm delete task | Network-free modals | — |
| Smart Home confirm dialogs | `DevicesTab.kt:169`, `IntentView.kt:219`, `ScenesView` | Confirm security-critical actions | `showAndWait()` on FX thread (correct) | — |
| Security Sessions confirm | `SecuritySessionsView.kt:223` | Confirm HIGH-risk revoke | — | — |
| Media job create form | `features/media/MediaJobCreateForm.kt` | Presentational job-submit form | No I/O | — |

---

## D. Dead / orphaned screen files (shipped but unreachable)

Confirmed by whole-tree construction grep — none are reached from `ShellRoot.routeView()` and none are embedded by a live view.

| File | Was | Why dead | Latent issues if revived |
|------|-----|----------|--------------------------|
| `features/life/LifeView.kt` | Old Life screen | `@Deprecated` (`:18`); shell routes `LIFE → LifeMapView` | Wraps dead `LifeTab` |
| `ui/tabs/LifeTab.kt` | Legacy Life tab | Only constructed by dead `LifeView` (`:22`) | **4 FX-thread blocking apiClient calls** (`:67,72,107,118,141`); 12 emoji |
| `features/smarthome/AutomationsView.kt` | Automation rules + simulate | Built but never mounted by `SmartHomeView` | raw trigger/action enums; internal path in subtitle |
| `features/smarthome/DeviceStateHistoryView.kt` | Device state history | Built but never mounted | raw action + raw stateJson shown |
| `ui/tabs/HomeTab.kt` | Legacy Home tab | Constructed nowhere; superseded by `HomeView` | 10 inline styles |
| `ui/tabs/AnalyticsTab.kt` | Legacy Analytics tab | Constructed nowhere; superseded by `AnalyticsView` | 10 emoji icons; 2×400px fixed cols; hand-rolled regex JSON |
| `ui/tabs/SettingsTab.kt` | Legacy Settings tab | Constructed nowhere; superseded by `SettingsView` | Theme combo **no-op** (`:136-139`); 7 emoji; raw service names listed (`:159-165`) |
| `view/SettingsDialog.kt` | Old settings dialog | Referenced nowhere | asymmetric padding |

---

## Screen-count summary

- **25 navigable routes** (top-level screens) — of which **3 render legacy embedded tabs verbatim** (Voice→VoiceTab, PC Control→PcControlTab, Smart Home→DevicesTab).
- **+2 live embedded sub-screens** (Smart Home ▸ Intent, ▸ Scenes) → **27 real screens**.
- **6 chrome/overlay surfaces** (login, onboarding, command palette, top bar, nav pane, tray) + **~7 modal dialog families**.
- **8 dead / orphaned screen files** shipped in the build (incl. 2 fully-built Smart Home sub-screens never mounted).
