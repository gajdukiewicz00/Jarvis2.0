# Usability Findings — desktop-javafx (baseline)

Branch: `feat/complete-ui-ux-overhaul`. Read-only audit of the Kotlin views.
Severity model: **BLOCKER** (misleads a user/demo or hangs the app) · **HIGH** (real bug / quality gap) · **MEDIUM** (maintainability / consistency) · **LOW** (polish).

Context you need for every finding below: `ApiClient` (`api/ApiClient.kt:32-62`) is a **fully synchronous blocking** client — `HttpURLConnection`, `CONNECT_TIMEOUT_MS = 10_000`, `DEFAULT_READ_TIMEOUT_MS = 10_000` (`:23-24`), wrapped in `executeWithAuthRetry` (`:415-427`) so a 401 can double the stall. Any call not on a worker freezes the JavaFX Application Thread.

**Fair framing:** this branch already built a genuinely good honesty system — `features/status/StatusLevel.kt` (401/403 = PROTECTED/reachable), `agent/status/StatusAggregator.kt`, and `features/controlcenter/FeatureMaturity.kt`. The new shell-native views (Diagnostics, AI Runtime, Service Status, Agent Swarm, Memory, Finance, Media Jobs, top bar) use it correctly and thread their I/O. The findings cluster in (a) the **embedded legacy tabs**, (b) the **Control Center static grid**, (c) **leaked internals**, and (d) **mixed-language copy**.

---

## BLOCKER

### B1 — Control Center landing shows a wall of hardcoded green "READY" status cards, unbacked by any probe
`features/controlcenter/ControlCenterView.kt:399-408` (`SERVICES` list), rendered by `statusCard()` `:266-283`.
The first screen every user sees renders 8 "System Status" cards — RAG Memory, Obsidian Search, Voice Gateway, STT (Vosk), TTS (Piper), PC Control, Proactive, Android Sync — each pinned to `State.READY`/`State.CONFIRMATION` **at compile time**, with authoritative-sounding detail like *"pgvector recall proven end-to-end"* and *"Neural voice, real WAV output"*. These never refresh and are shown **immediately next to** the genuinely-live overall badge and Brain card (`:89-134`). This is exactly the cross-screen dishonesty `StatusLevel`/`FeatureMaturity` were built to eliminate, reintroduced on the highest-traffic screen. The class doc (`:24-35`) even claims only the badge/Brain are live — the static grid contradicts it. Also note the hardcoded engine names (Vosk/Piper) may not match the deployed stack.
**Fix direction:** drive the grid from `ServiceStatusReadModel` + `FeatureMaturityRegistry`, or delete it.

### B2 — Core "Send to Orchestrator" call blocks the JavaFX thread → up to ~10-20s app freeze
`ui/tabs/PcControlTab.kt:242` — `apiClient.post("/orchestrator/execute", …)` runs **inside the button handler** (`sendBtn.setOnAction { … }` `:238-249`) with no worker thread. On a slow/unreachable gateway the whole UI hangs for the 10s read timeout (≈20s if a 401 retry fires). Same file also spawns local process probes (`which`, dependency checks) synchronously on the FX thread during `init` (`:40`) and `refresh()` (`:80-82`), and every action button runs `systemControl.*` synchronously (`:263-271`). PC Control is tagged **READY** in `FeatureMaturity.kt:53`, so the honesty badge overclaims a screen that can freeze on its primary action.

---

## HIGH

### H1 — Second FX-thread freeze: the Life Map "Refresh" button chains blocking HTTP on the UI thread
`lifemap/LifeMapPanel.kt:88-89` — the per-section Refresh button calls `refreshAll()` directly in `setOnAction`; `refreshAll()` (`:136-148`) synchronously calls `client.fetchSummary/fetchWarnings/fetchActivity` plus provider lambdas, the last of which does `apiClient.get("/memory/recent…")` (`features/life/LifeMapProviders.kt:73`). One click = several blocking HTTP calls in series on the FX thread. (The 15s scheduled poll `:44,129-133` is correctly off-thread — only the button is wrong.)

### H2 — The "complete UI/UX overhaul" is a re-skin for the three heaviest routes
`features/voice/VoiceView.kt:30`, `features/pccontrol/PcControlView.kt:13`, `features/smarthome/SmartHomeView.kt:21` each construct and embed a legacy `ui/tabs/*Tab.kt` **verbatim** (2001-line `VoiceTab`, emoji-laden `PcControlTab`, inline-styled `DevicesTab`). The new design system, `StatusLevel`, and CSS tokens stop at the wrapper; the actual pixels users touch on Voice / PC Control / Smart Home are the old tabs. Any "overhaul complete" claim is inaccurate for these routes.

### H3 — Design-system bypass: hardcoded colors, inline styles, and emoji icons ignore the existing token system
A real token system exists — **15 `-jarvis-*` tokens** (color + spacing) defined in both `shell.css` and `stark-lab.css` — yet **only 1 Kotlin file references it**. The views instead hardcode: **34 distinct hex colors across 83 occurrences** in `.kt`, **139 inline `-fx-…` style declarations across 8 files**, and **~96 emoji occurrences** used as UI icons. Worst offenders: `ControlCenterView.kt` (37 inline styles + 6 `ACCENT_*` hex consts `:362-367`), `VoiceTab.kt` (38 inline, e.g. hardcoded `#E74C3C` `:533`), `PcControlTab.kt` (36 emoji icons `:30,97-163`). This is the quantitative justification for a design system (see `information-architecture.md` §Design-system metrics).

### H4 — Internal API paths printed as user-facing labels
`features/planner/PlannerView.kt:166,180,194,206,221` print raw endpoints (`/api/v1/tools/todo/create`, `/api/v1/planner/plan/mode`, `/planner/daily?date=<tomorrow>` …) as **section subtitles**. Same anti-pattern in `features/analytics/AnalyticsView.kt:161` and `features/insights/InsightsView.kt:168` (endpoint path as a card label). End users should never see route strings.

### H5 — Raw microservice ids and internal enum values shown as end-user text
- `features/status/ServiceStatusView.kt:239` renders raw service ids: **"backend-api-gateway", "voice-gateway", "llm-service", "memory-service", "vision-security"** (from `StatusAggregator.kt:107-113`).
- Raw enums surfaced as pill/label text: Agent Swarm role + task-status (`AgentSwarmView.kt:113,314`), Smart Home action enums (`ScenesView.kt:249`, `DevicesTab` provider `:120`), Memory scope/source (`MemoryView.kt:351,367`), Diagnostics ("Runtime READY", "UNAUTHORIZED", `DiagnosticsView.kt:337,461,725`), confidence "MEDIUM/LOW" (`FinanceReviewView.kt:207-211`), AI lifecycle "WARMING_UP"/"llm-only" (`AiView.kt:450,478`), Vision "READY"/"UNAVAILABLE" (`VisionSecurityView.kt:307,455`).

---

## MEDIUM

### M1 — Mixed Russian/English user-facing copy on an otherwise English shell
Pervasive. Whole login error set is Russian: `controller/LoginController.kt:61,145,146,150,195`. Hardcoded Russian strings in English screens: `SecurityView.kt:120`, `SecuritySessionsView.kt:174`, `PlannerView.kt:611`, `MemoryView.kt:74,274`, `AnalyticsView.kt:214,236,261`, `InsightsView.kt:152`, `ProactiveView.kt:131`, `SyncPairingView.kt:129`, `BrainChatView.kt:146,187`, `FinanceView.kt:43`. There is an i18n resource bundle (`resources/messages_*.properties`) that these strings bypass.

### M2 — Eight dead / orphaned screen files shipped in the build
Never reached from `ShellRoot.routeView()` and never embedded: `features/life/LifeView.kt` (`@Deprecated :18`), `ui/tabs/LifeTab.kt`, `features/smarthome/AutomationsView.kt`, `features/smarthome/DeviceStateHistoryView.kt`, `ui/tabs/HomeTab.kt`, `ui/tabs/AnalyticsTab.kt`, `ui/tabs/SettingsTab.kt`, `view/SettingsDialog.kt`. Two of these (`AutomationsView`, `DeviceStateHistoryView`) are fully-built Smart Home sub-screens that a user can never open. Dead code inflates the emoji/inline-style counts and confuses "what is the real UI".

### M3 — Stale data left on screen after a refresh failure (silent-ish failure)
On a failed poll, several screens flip only a small feedback pill/timestamp and **keep the previous values visible**, so a prior "READY" and stale metrics can persist after the service actually went down: `ServiceStatusView.kt:181-187` (rows not cleared), `DiagnosticsView.kt:320-325` (runtime/endpoint sections retained), `VisionSecurityView.kt:424-431` (serviceStatus + capability pills retained).

### M4 — Overflow / clip risk from fixed pixel widths + non-wrapping rows under `hbarPolicy = NEVER`
Screens set `hbarPolicy = NEVER` + `isFitToWidth = true`, so anything wider than the window is **clipped, not scrolled**. Highest risk: `MemoryView.kt:182-210` (a 5-control search row + three non-wrapping button rows). Also fixed-px controls in `VoiceTab.kt:410,448,509,531`, `PcControlTab.kt:234,258`, fixed tile widths in `ControlCenterView.kt:215,279` (248/262px), and the dead `AnalyticsTab.kt:91` (two 400px columns ≈ 800px). Finance/Planner mostly use wrapping `FlowPane` and are safe.

### M5 — Vision Security bypasses the canonical StatusLevel honesty model
`features/vision/VisionSecurityView.kt:570-582` maps raw backend strings to tones with an ad-hoc `toneForService`/`toneForCapability` instead of `StatusLevel`. It has **no PROTECTED/401 concept**, so an auth-gated vision endpoint reads as error "Unavailable" — the one status surface that diverges from the shell's own rules.

### M6 — ApiClient collapses 403 / 503-FEATURE_DISABLED into generic exceptions
`api/ApiClient.kt:386-404`: 403 → `AccessDeniedException`, 404/503 → generic `Exception`. So every `apiClient`-based action screen (Security, Vision, Smart Home, Memory…) **cannot** render an auth-gated endpoint as `PROTECTED` or a disabled feature as `DISABLED` — it shows an error state. This contradicts the StatusAggregator/StatusLevel philosophy the shell otherwise upholds (only the OkHttp `StatusAggregator` path classifies 401/403 correctly).

### M7 — Aggregate status pills overstate health
`AnalyticsView.kt:181-183` and `InsightsView.kt:126-128` show overall "Ready" when **any one** of several endpoints is up; `PlannerView.kt:272` shows top-level "Ready" while individual briefs failed to per-section "Временно недоступно" (`:611`). Per-item state is honest, but the summary badge rounds up.

### M8 — Emoji used as functional UI icons in live screens
Beyond the design-system point (H3), emoji carry meaning as icons here: `PcControlTab.kt` section headers + action buttons (🔊🎵📱⌨️🪟🎯💬, `:46-163`), `VoiceTab.kt` buttons (🎤 `:91`, ⏹ `:92`, ↻ `:100`, 🔴 recording `:1668`), `ControlCenterView.kt` panel headers (✅🙋🎙🗣⌨, `:153,154,157,158,309`), `DevicesTab` status glyphs (✓✗⚠). Emoji rendering is platform/font-dependent and not accessible; these should be real icon assets or text labels.

---

## LOW

### L1 — Dead Settings-tab theme control is a no-op
`ui/tabs/SettingsTab.kt:136-139` — the Theme `ComboBox` ("Light"/"Dark") has no change listener, so selecting a theme does nothing. Mitigated only by the file being dead code (M2).

### L2 — Login `HttpClient` built without a connect timeout
`controller/LoginController.kt:28` — `HttpClient.newBuilder().build()` has no connect timeout. It runs off-thread (no UI freeze), but a hung connect leaves the login button disabled until the catch path fires, which may never happen.

### L3 — Unverified infrastructure claim shown to end users
`features/sync/SyncPairingView.kt:42` subtitle asserts *"NodePort 30095 is open on the cluster"* — an environment claim the client never verifies, presented as fact.

### L4 — Dead injected dependencies
`apiClient` is injected into `VoiceTab` but never used (`ui/tabs/VoiceTab.kt:80`); `memoryServiceBaseUrl` param is unused in `AiReadModel.kt:21`. Harmless but misleading about data flow.

### L5 — Two landing screens (Control Center + Home) with overlapping purpose
`CONTROL_CENTER` and `HOME` (`ShellRoot.kt:231,238`) both act as dashboards/launchers with different status models — users get two "home" entry points. Consolidate (see IA doc).

---

## Threading scorecard (FX-thread blocking of the blocking `ApiClient`)

- **Clean (worker + `Platform.runLater`):** Brain, VoiceHelp, Memory, Finance, FinanceReview, Planner, Analytics, Insights, Proactive, Security, SecuritySessions, Vision, Diagnostics, AI, ServiceStatus, Settings, AgentSwarm, MediaJobs, SmartHome sub-views, top bar, Control Center — the large majority.
- **Blocks the FX thread:** `PcControlTab.kt:242` (B2), `lifemap/LifeMapPanel.kt:88-89` (H1). Plus dead-code `LifeTab.kt:67,72,107,118,141` (would block if revived).
