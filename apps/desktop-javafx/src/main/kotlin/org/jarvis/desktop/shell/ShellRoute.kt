package org.jarvis.desktop.shell

/** Task-first navigation sections. Enum order is the order sections appear in the nav. */
enum class NavSection(val displayName: String) {
    HOME("Home"),
    ASSISTANT("Assistant"),
    PLANNER("Planner"),
    FINANCE("Finance"),
    MEMORY("Memory"),
    AUTOMATION("Automation"),
    SECURITY("Security"),
    DIAGNOSTICS("Diagnostics"),
    SETTINGS("Settings"),
}

enum class ShellRoute(
    val title: String,
    val navLabel: String,
    val section: NavSection
) {
    CONTROL_CENTER("Control Center", "Control Center", NavSection.HOME),
    HOME("Home", "Home", NavSection.HOME),
    BRAIN("Brain / AI Chat", "Brain / Chat", NavSection.ASSISTANT),
    VOICE_HELP("Voice — Ты можешь сказать", "Voice Commands", NavSection.ASSISTANT),
    VOICE("Voice", "Voice Control", NavSection.ASSISTANT),
    MEMORY("Memory", "Memory", NavSection.MEMORY),
    FINANCE("Finance", "Finance", NavSection.FINANCE),
    PLANNER("Planner", "Planner", NavSection.PLANNER),
    LIFE("Life", "Life", NavSection.PLANNER),
    ANALYTICS("Analytics", "Analytics", NavSection.FINANCE),
    INSIGHTS("Analytics Insights", "Insights", NavSection.FINANCE),
    SMART_HOME("Smart Home", "Smart Home", NavSection.AUTOMATION),
    PC_CONTROL("PC Control", "PC Control", NavSection.AUTOMATION),
    VISION_SECURITY("Vision Security / CV", "Vision Security / CV", NavSection.SECURITY),
    PROACTIVE("Proactive", "Proactive", NavSection.AUTOMATION),
    SECURITY("Security / Privacy", "Security / Privacy", NavSection.SECURITY),
    SECURITY_SESSIONS("Security Sessions & Audit", "Sessions & Audit", NavSection.SECURITY),
    AGENT_SWARM("Agent Swarm", "Agent Swarm", NavSection.AUTOMATION),
    MEDIA_JOBS("Media Jobs", "Media Jobs", NavSection.AUTOMATION),
    FINANCE_REVIEW("Finance Review Inbox", "Finance Review", NavSection.FINANCE),
    SYNC("Sync / Pairing", "Sync / Pairing", NavSection.DIAGNOSTICS),
    DIAGNOSTICS("Diagnostics", "Diagnostics", NavSection.DIAGNOSTICS),
    AI("AI Runtime", "AI", NavSection.DIAGNOSTICS),
    LOGS("Logs", "Logs", NavSection.DIAGNOSTICS),
    SERVICE_STATUS("Service Status", "Service Status", NavSection.DIAGNOSTICS),
    SETTINGS("Settings", "Settings", NavSection.SETTINGS);

    /**
     * The primary route a *secondary* destination lives under. Secondary routes stay fully
     * reachable (command palette + links from their parent screen) but are NOT rendered as
     * top-level navigation entries, so the sidebar shows one authoritative destination per task
     * instead of near-duplicates (e.g. Control Center vs Home, Finance vs its Review inbox,
     * Analytics vs its Insights). Computed (not a constructor arg) so enum init order is irrelevant.
     */
    val parent: ShellRoute?
        get() = when (this) {
            HOME -> CONTROL_CENTER
            VOICE_HELP -> VOICE
            FINANCE_REVIEW -> FINANCE
            INSIGHTS -> ANALYTICS
            SECURITY_SESSIONS -> SECURITY
            AI -> DIAGNOSTICS
            LOGS -> DIAGNOSTICS
            else -> null
        }

    /** A primary route is a top-level navigation destination (shown in the sidebar). */
    val isPrimary: Boolean
        get() = parent == null

    companion object {
        /**
         * Returns only routes whose prerequisites are met in the current runtime.
         *
         * AI requires LLM or memory to be enabled in launcher settings.
         * Other major product tabs stay visible even when their backing service
         * may be unavailable, so the screen itself can surface the real error
         * or empty state instead of disappearing from navigation.
         */
        @Suppress("UNUSED_PARAMETER")
        fun visibleRoutes(
            runtimeMode: String,
            llmEnabled: Boolean,
            memoryEnabled: Boolean
        ): List<ShellRoute> {
            return entries.filter { route ->
                when (route) {
                    AI -> llmEnabled || memoryEnabled
                    else -> true
                }
            }
        }
    }
}
