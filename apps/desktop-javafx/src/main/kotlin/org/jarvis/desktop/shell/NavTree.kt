package org.jarvis.desktop.shell

/**
 * A child destination under a primary nav group. It may point at a distinct [route], or deep-link
 * into a route's sub-view via [viewHint] (e.g. Planner's Today/Focus/… view modes, which are one
 * route with several in-view lenses). [viewHint] is delivered to a [DeepLinkTarget] view after
 * navigation.
 */
data class NavChild(val label: String, val route: ShellRoute, val viewHint: String? = null)

/**
 * One of the exactly-nine PRIMARY top-level navigation destinations. Clicking the group navigates to
 * its [primary] destination (with an optional [primaryHint]); its [children] expand/collapse beneath
 * it. Groups with no children are simple leaves (Home / Memory / Settings).
 */
data class NavGroup(
    val title: String,
    val primary: ShellRoute,
    val primaryHint: String? = null,
    val children: List<NavChild> = emptyList(),
) {
    val hasChildren: Boolean get() = children.isNotEmpty()
}

/**
 * The authoritative navigation tree: EXACTLY nine primary destinations, everything else a child.
 * The command palette and sidebar both build from this + the [ShellRoute] registry, so there is one
 * source of truth and no duplicate top-level destinations. Routes not present here (e.g. LIFE,
 * INSIGHTS) remain reachable through the command palette and contextual links — no functionality is
 * lost — they are simply not top-level clutter.
 */
object NavTree {
    val GROUPS: List<NavGroup> = listOf(
        NavGroup("Home", ShellRoute.CONTROL_CENTER),
        NavGroup(
            "Assistant", ShellRoute.BRAIN,
            children = listOf(
                NavChild("Chat", ShellRoute.BRAIN),
                NavChild("Voice", ShellRoute.VOICE),
                NavChild("History", ShellRoute.VOICE_HELP),
            )
        ),
        NavGroup(
            "Planner", ShellRoute.PLANNER, primaryHint = "today",
            children = listOf(
                NavChild("Today", ShellRoute.PLANNER, "today"),
                NavChild("Focus", ShellRoute.PLANNER, "focus"),
                NavChild("Upcoming", ShellRoute.PLANNER, "upcoming"),
                NavChild("All", ShellRoute.PLANNER, "all"),
                NavChild("Completed", ShellRoute.PLANNER, "completed"),
            )
        ),
        NavGroup(
            "Finance", ShellRoute.FINANCE,
            children = listOf(
                NavChild("Overview", ShellRoute.FINANCE),
                NavChild("Transactions", ShellRoute.FINANCE, "transactions"),
                NavChild("Review", ShellRoute.FINANCE_REVIEW),
                NavChild("Analytics", ShellRoute.ANALYTICS),
            )
        ),
        NavGroup("Memory", ShellRoute.MEMORY),
        NavGroup(
            "Automation", ShellRoute.PC_CONTROL,
            children = listOf(
                NavChild("PC Control", ShellRoute.PC_CONTROL),
                NavChild("Agents", ShellRoute.AGENT_SWARM),
                NavChild("Media", ShellRoute.MEDIA_JOBS),
                NavChild("Smart Home", ShellRoute.SMART_HOME),
                NavChild("Proactive", ShellRoute.PROACTIVE),
            )
        ),
        NavGroup(
            "Security", ShellRoute.SECURITY,
            children = listOf(
                NavChild("Privacy", ShellRoute.SECURITY),
                NavChild("Vision", ShellRoute.VISION_SECURITY),
                NavChild("Sessions", ShellRoute.SECURITY_SESSIONS),
                NavChild("Audit", ShellRoute.SECURITY_SESSIONS, "audit"),
            )
        ),
        NavGroup(
            "Diagnostics", ShellRoute.DIAGNOSTICS,
            children = listOf(
                NavChild("Overview", ShellRoute.DIAGNOSTICS),
                NavChild("Services", ShellRoute.SERVICE_STATUS),
                NavChild("AI Runtime", ShellRoute.AI),
                NavChild("Audio", ShellRoute.DIAGNOSTICS, "audio"),
                NavChild("Sync", ShellRoute.SYNC),
                NavChild("Logs", ShellRoute.LOGS),
            )
        ),
        NavGroup("Settings", ShellRoute.SETTINGS),
    )

    /** The nine primary top-level destinations, in sidebar order. */
    val PRIMARY_ROUTES: List<ShellRoute> get() = GROUPS.map { it.primary }

    /** The group a route belongs to (primary or child), for active-parent highlighting. */
    fun groupFor(route: ShellRoute): NavGroup? =
        GROUPS.firstOrNull { it.primary == route || it.children.any { c -> c.route == route } }
}

/**
 * A routed view that can respond to a deep-link sub-view request (e.g. Planner selecting the "focus"
 * lens, Finance opening its "transactions" tab). Applied by the shell after navigation. Optional —
 * a view that doesn't implement it simply ignores hints.
 */
interface DeepLinkTarget {
    fun applyViewHint(hint: String)
}
