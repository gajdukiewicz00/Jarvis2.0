# Information Architecture — current → target (desktop-javafx)

Branch: `feat/complete-ui-ux-overhaul`. Grounded in `shell/ShellRoute.kt`, `shell/ShellRoot.kt:225-279`, and the per-screen code audit.

---

## Current IA (what the code does today)

The shell is a **single flat list of 25 routes** (`ShellRoute` enum) rendered in one nav pane (`ShellNavPane`), with no grouping, no hierarchy, and two competing "home" screens. Ordering is roughly historical, not task-based:

```
Control Center · Home · Brain/Chat · Voice Commands · Voice Control · Memory ·
Finance · Planner · Life · Analytics · Insights · Smart Home · PC Control ·
Vision Security · Proactive · Security/Privacy · Sessions & Audit · Agent Swarm ·
Media Jobs · Finance Review · Sync/Pairing · Diagnostics · AI · Service Status · Settings
```

Problems with the current IA:
- **No grouping** — 25 peer items; related concerns are scattered (e.g. Security/Privacy, Sessions & Audit, and Vision Security are three separate top-level items; Diagnostics, AI Runtime, and Service Status are three more).
- **Two landing pages** — Control Center and Home overlap (finding L5).
- **Diagnostics fragmentation** — health/observability is split across Diagnostics + AI Runtime + Service Status + the Voice tab's own diagnostics + Sync, with different status vocabularies.
- **Orphaned depth** — Smart Home actually contains 4 sub-screens in code (Devices, Intent, Scenes, + unmounted Automations & Device History) but the nav shows it as one flat item.
- **Assistant is split** — Brain/Chat, Voice Control, and Voice Commands are three peers with no "Assistant" home; there is no conversation History surface at all.

---

## Target IA (recommended grouped navigation)

Grouped, task-first nav. Each leaf carries a maturity chip (see maturity table) so users can tell real from scaffold — reuse the existing `FeatureMaturity` enum/registry, which already renders honest badges on Control Center tiles.

```
Home                         ← merge CONTROL_CENTER + HOME (one dashboard/launcher)
Assistant
 ├─ Chat                     ← BRAIN
 ├─ Voice                    ← VOICE  (rebuild the embedded VoiceTab into a shell-native screen)
 ├─ Voice Commands           ← VOICE_HELP  (command catalog)
 └─ History                  ← NEW (no surface exists today)
Planner                      ← PLANNER
Finance
 ├─ Overview                 ← FINANCE
 ├─ Review Inbox             ← FINANCE_REVIEW
 └─ Analytics / Insights     ← ANALYTICS + INSIGHTS  (spend/day-score live here)
Memory                       ← MEMORY
Automation
 ├─ PC Control               ← PC_CONTROL  (rebuild embedded PcControlTab; fix FX-thread freeze B2)
 ├─ Agents                   ← AGENT_SWARM
 ├─ Media                    ← MEDIA_JOBS
 └─ Smart Home               ← SMART_HOME (Devices) + Scenes + Intent + Automations + Device History
Security
 ├─ Vision                   ← VISION_SECURITY  (adopt StatusLevel — finding M5)
 ├─ Sessions                 ← SECURITY_SESSIONS
 ├─ Audit                    ← SECURITY_SESSIONS (audit trail view of the same screen)
 └─ Privacy                  ← SECURITY
Diagnostics
 ├─ Overview                 ← DIAGNOSTICS
 ├─ Services                 ← SERVICE_STATUS
 ├─ AI Runtime               ← AI
 ├─ Audio                    ← NEW (extract voice STT/TTS diagnostics out of VoiceTab)
 ├─ Sync                     ← SYNC
 └─ Logs                     ← DIAGNOSTICS log preview (promote to its own tab)
Life / Wellness              ← LIFE (Life Map)  — sits under Home or its own area
Proactive                    ← PROACTIVE  — surfaced under Assistant or Diagnostics
Settings                     ← SETTINGS
```

### Judgment calls (not dictated by the brief, called out explicitly)
- **Analytics + Insights** are expense/day-score analytics → placed under **Finance**. If they broaden beyond spend, promote to a top-level "Insights".
- **Life Map** is a cross-domain dashboard → nest under **Home** (or a dedicated "Wellness" area). It is not "automation".
- **Proactive** observes host-side and is EXPERIMENTAL → surface under **Assistant** (or **Diagnostics** as an observability feed) rather than as a top-level peer.
- **Sync** is not user-facing automation; it is an environment/health concern → placed under **Diagnostics** (honestly "Not configured").
- **Audio diagnostics** and **conversation History** are *new* surfaces the target IA needs; today audio diagnostics are buried inside the 2001-line `VoiceTab` and History does not exist.

---

## Current → target route map (complete)

| Current route (`ShellRoute`) | Current file | Target location | Maturity (code-grounded) |
|------------------------------|--------------|-----------------|--------------------------|
| CONTROL_CENTER | `ControlCenterView.kt` | **Home** (merge) | Beta — honest live badge, but static fake-READY grid (BLOCKER B1) |
| HOME | `HomeView.kt` | **Home** (merge) | Ready — honest, observer-driven |
| BRAIN | `BrainChatView.kt` | Assistant ▸ Chat | **Ready** — real `/llm/chat`, threaded, honest |
| VOICE | `VoiceView.kt`→`VoiceTab.kt` | Assistant ▸ Voice | **Beta** — works, but legacy embedded tab |
| VOICE_HELP | `VoiceHelpView.kt` | Assistant ▸ Voice Commands | **Ready** — real `/voice/help` |
| — (none) | — | Assistant ▸ History | **Not built** |
| PLANNER | `PlannerView.kt` | Planner | **Ready** — real; UX leaks API paths (H4) |
| FINANCE | `FinanceView.kt` | Finance ▸ Overview | **Ready** — real |
| FINANCE_REVIEW | `FinanceReviewView.kt` | Finance ▸ Review Inbox | **Beta** — real + disclosed in-memory queue |
| ANALYTICS | `AnalyticsView.kt` | Finance ▸ Analytics | **Beta** — real charts, honest per-card |
| INSIGHTS | `InsightsView.kt` | Finance ▸ Insights | **Beta** — real |
| MEMORY | `MemoryView.kt` | Memory | **Ready** — real, threaded, honest |
| PC_CONTROL | `PcControlView.kt`→`PcControlTab.kt` | Automation ▸ PC Control | **Beta** (registry says READY) — FX-thread freeze B2; overclaimed |
| AGENT_SWARM | `AgentSwarmView.kt` | Automation ▸ Agents | **Beta** — real |
| MEDIA_JOBS | `MediaJobsView.kt` | Automation ▸ Media | **Mock (honest)** — mode badge shows MOCK/REAL/MIXED |
| SMART_HOME | `SmartHomeView.kt`→`DevicesTab.kt` | Automation ▸ Smart Home ▸ Devices | **Beta** — real; legacy embedded tab |
| (embedded) IntentView | `IntentView.kt` | Automation ▸ Smart Home ▸ Intent | **Beta** — real |
| (embedded) ScenesView | `ScenesView.kt` | Automation ▸ Smart Home ▸ Scenes | **Beta** — real |
| (unmounted) AutomationsView | `AutomationsView.kt` | Automation ▸ Smart Home ▸ Automations | **Beta but DEAD** — never mounted (M2) |
| (unmounted) DeviceStateHistoryView | `DeviceStateHistoryView.kt` | Automation ▸ Smart Home ▸ History | **Beta but DEAD** — never mounted (M2) |
| VISION_SECURITY | `VisionSecurityView.kt` | Security ▸ Vision | **Beta** — real; bypasses StatusLevel (M5) |
| SECURITY_SESSIONS | `SecuritySessionsView.kt` | Security ▸ Sessions + Audit | **Beta** — real, OWNER-gated |
| SECURITY | `SecurityView.kt` | Security ▸ Privacy | **Beta** — real toggle |
| DIAGNOSTICS | `DiagnosticsView.kt` | Diagnostics ▸ Overview + Logs | **Ready** — honest reference |
| SERVICE_STATUS | `ServiceStatusView.kt` | Diagnostics ▸ Services | **Ready** — honest reference |
| AI | `AiView.kt` | Diagnostics ▸ AI Runtime | **Ready** — honest, GPU single-source |
| SYNC | `SyncPairingView.kt` | Diagnostics ▸ Sync | **Not configured / Unavailable** — honestly reported |
| PROACTIVE | `ProactiveView.kt` | Assistant ▸ Proactive (or Diagnostics) | **Experimental** — host-side, 404-honest |
| LIFE | `LifeMapView.kt` | Home ▸ Life / Wellness | **Beta** — real; Refresh blocks FX thread (H1) |
| SETTINGS | `SettingsView.kt` | Settings | **Ready** — real |
| — | `LifeView.kt`, `LifeTab.kt`, `HomeTab.kt`, `AnalyticsTab.kt`, `SettingsTab.kt`, `SettingsDialog.kt` | **Delete** | Dead (M2) |

---

## Maturity legend (grounded in what the code actually does)

| State | Meaning | Examples (this codebase) |
|-------|---------|--------------------------|
| **Ready** | Real backend end-to-end, threaded, honest status | Brain, Memory, Finance, Planner, VoiceHelp, Diagnostics, AI Runtime, Service Status, Settings, Home |
| **Beta** | Functional but rough / legacy-embedded / minor honesty gaps | Voice, Smart Home, PC Control*, Vision, Agent Swarm, Finance Review, Analytics, Insights, Life, Security, Sessions |
| **Experimental** | Observes/reasons but the full loop is unproven | Proactive |
| **Mock** | UI real, data synthetic — **and says so** | Media Jobs (mode badge) |
| **Not configured / Unavailable** | Needs a prerequisite the runtime lacks | Sync (needs paired phone) |

\* PC Control is tagged READY in `FeatureMaturity.kt:53` but has a blocking-UI defect (B2) — the audit downgrades it to Beta until fixed.

The registry (`FeatureMaturity.kt:46-79`) already encodes most of this honestly; the audit's only material disagreements are **PC Control (READY→Beta)** and the **Control Center static grid (needs to become live)**.

---

## Design-system metrics (justification for a token-based system)

A `-jarvis-*` token system **already exists** (15 tokens: color + spacing, defined in both `shell.css` and `stark-lab.css`) — but the view code largely ignores it (**only 1 `.kt` file references `-jarvis-`**). Measured across `features/`, `ui/`, `shell/`, `view/` and `resources/css/`:

| Dimension | Count | Evidence |
|-----------|-------|----------|
| Distinct hardcoded hex colors in Kotlin | **34** (83 occurrences) | e.g. `ControlCenterView.kt:362-367`, `VoiceTab.kt:533`, `DevicesTab` inline styles |
| Color literals in CSS | 44 hex + 41 rgba (**~85**) | `login.css` alone is a separate 17-hex island, no tokens |
| Design tokens actually defined | 15 `-jarvis-*` | `shell.css` / `stark-lab.css` `.root` |
| Inline `-fx-…` style declarations | **139** across **8 files** | ControlCenter (37), VoiceTab (38), DevicesTab (13), + dead tabs |
| Button stylings (variants) | **~9** | CSS: `.shell-action-button`, `-danger`, `-primary`, `.primary-button`, `.shell-nav-button`, `.shell-panic-button`; + inline per-feature accent buttons; + legacy tab inline buttons |
| Distinct font sizes (no type scale) | **~17** | CSS 14 (11–26px incl. 12.5/13.5/14.5) + inline `.kt` 11 (9,10,11,12,13,14,15,16,18,20,28) |
| Distinct `-fx-background-radius` values | **13** | 3,4,5,6,8,10,12,14,16,18,20,999 + blank |
| Padding values | sprawling | 0,2,3,4,5,6,7,8,10,12,14,16,18 (+ `10 20`, `0.25`) |
| Emoji used as UI icons | **~96 occurrences / ~40 glyphs** | live: PcControlTab (36), VoiceTab (~4 buttons), ControlCenter (5 headers), DevicesTab (✓✗⚠); dead: AnalyticsTab/SettingsTab/LifeTab |

**Takeaway:** the pieces of a design system exist (15 tokens, ~153 CSS classes, honest status vocabulary) but are not enforced — feature views hardcode color/typography/spacing and reach for emoji instead of an icon set. A single enforced token + component layer (buttons, status pill, card, section header, icon set) would collapse 34 ad-hoc hex → the 15 tokens, ~9 button stylings → 2-3 variants, ~17 font sizes → a 5-6 step scale, and remove emoji-as-icons.
