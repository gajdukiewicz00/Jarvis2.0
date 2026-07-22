package org.jarvis.desktop.shell

import javafx.application.Platform
import javafx.geometry.Insets
import javafx.geometry.Pos
import javafx.scene.Node
import javafx.scene.control.Label
import javafx.scene.control.ScrollPane
import javafx.scene.control.ToggleButton
import javafx.scene.control.ToggleGroup
import javafx.scene.layout.Priority
import javafx.scene.layout.VBox
import java.util.EnumMap

/**
 * Left navigation. Structure (fixes the "nav items become unreachable when the window is small or
 * scaled" problem):
 *
 *   VBox (this)
 *   ├─ ScrollPane  ← the grouped nav items, vertically SCROLLABLE (Vgrow), fitToWidth, no h-scroll
 *   └─ Label       ← fixed footer, ALWAYS reachable (never inside the scroll)
 *
 * Items are grouped under task-first section headers (Home / Assistant / Planner / Finance /
 * Memory / Automation / Security / Diagnostics / Settings). The active route is auto-scrolled into
 * view. Routes are not renamed/removed here (the route registry is unchanged) — grouping is
 * presentational, so existing navigation tests keep working.
 */
class ShellNavPane(
    private val navigator: ShellNavigator,
    private val visibleRoutes: List<ShellRoute> = ShellRoute.entries
) : VBox() {
    private val routeGroup = ToggleGroup()
    private val navButtons = EnumMap<ShellRoute, ToggleButton>(ShellRoute::class.java)
    private val itemsBox = VBox(3.0).apply { styleClass += "shell-nav-items" }
    private val scroll = ScrollPane(itemsBox).apply {
        styleClass += "shell-nav-scroll"
        isFitToWidth = true
        hbarPolicy = ScrollPane.ScrollBarPolicy.NEVER
        vbarPolicy = ScrollPane.ScrollBarPolicy.AS_NEEDED
    }
    private val routeListener: (ShellRoute) -> Unit = { route ->
        navButtons[route]?.let {
            it.isSelected = true
            scrollIntoView(it)
        }
    }

    init {
        styleClass += "shell-nav"
        padding = Insets(16.0, 10.0, 12.0, 10.0)
        prefWidth = 224.0
        minWidth = 224.0
        spacing = 8.0

        // Group the visible routes under section headers (task-first IA). Any route not mapped
        // falls into "More" so nothing is ever dropped from navigation.
        val remaining = visibleRoutes.toMutableList()
        NAV_GROUPS.forEach { (groupTitle, groupRoutes) ->
            val present = groupRoutes.filter { it in remaining }
            if (present.isEmpty()) return@forEach
            addGroup(groupTitle, present)
            remaining.removeAll(present)
        }
        if (remaining.isNotEmpty()) addGroup("More", remaining)

        VBox.setVgrow(scroll, Priority.ALWAYS)
        val footer = Label("Jarvis · local-first").apply {
            styleClass += "shell-nav-footer"
            isWrapText = true
        }
        children.addAll(scroll, footer)

        navigator.addListener(routeListener)
    }

    /** An EXPANDABLE group: a clickable header toggles the visibility of its child route buttons. */
    private fun addGroup(title: String, routes: List<ShellRoute>) {
        val childBox = VBox(3.0)
        routes.forEach { childBox.children += navButton(it) }
        val header = ToggleButton(title).apply {
            isSelected = true
            styleClass += "shell-nav-group"
            maxWidth = Double.MAX_VALUE
            alignment = Pos.CENTER_LEFT
            selectedProperty().addListener { _, _, expanded ->
                childBox.isVisible = expanded
                childBox.isManaged = expanded
            }
            // Keep the group expanded if the active route lives inside it.
            setOnAction { /* toggle handled by selectedProperty */ }
        }
        itemsBox.children += header
        itemsBox.children += childBox
    }

    private fun navButton(route: ShellRoute): ToggleButton = ToggleButton(route.navLabel).apply {
        toggleGroup = routeGroup
        maxWidth = Double.MAX_VALUE
        alignment = Pos.CENTER_LEFT
        isWrapText = true
        styleClass += "shell-nav-button"
        setOnAction { navigator.navigateTo(route) }
        navButtons[route] = this
    }

    /** Scroll the nav so [node] is visible (only enough to reveal it — not aggressively centered). */
    private fun scrollIntoView(node: Node) {
        Platform.runLater {
            val content = scroll.content ?: return@runLater
            val viewportH = scroll.viewportBounds.height
            val contentH = content.boundsInLocal.height
            if (contentH <= viewportH) return@runLater
            val nodeMinY = node.boundsInParent.minY
            val nodeMaxY = node.boundsInParent.maxY
            val currentTop = scroll.vvalue * (contentH - viewportH)
            val newTop = when {
                nodeMinY < currentTop -> nodeMinY
                nodeMaxY > currentTop + viewportH -> nodeMaxY - viewportH
                else -> return@runLater
            }
            scroll.vvalue = (newTop / (contentH - viewportH)).coerceIn(0.0, 1.0)
        }
    }

    fun dispose() {
        navigator.removeListener(routeListener)
    }

    private companion object {
        /** Task-first grouping of the existing routes (presentational only). */
        val NAV_GROUPS: List<Pair<String, List<ShellRoute>>> = listOf(
            "Home" to listOf(ShellRoute.CONTROL_CENTER, ShellRoute.HOME),
            "Assistant" to listOf(ShellRoute.BRAIN, ShellRoute.VOICE, ShellRoute.VOICE_HELP),
            "Planner" to listOf(ShellRoute.PLANNER, ShellRoute.LIFE),
            "Finance" to listOf(
                ShellRoute.FINANCE, ShellRoute.FINANCE_REVIEW, ShellRoute.ANALYTICS, ShellRoute.INSIGHTS
            ),
            "Memory" to listOf(ShellRoute.MEMORY),
            "Automation" to listOf(
                ShellRoute.PC_CONTROL, ShellRoute.AGENT_SWARM, ShellRoute.MEDIA_JOBS,
                ShellRoute.SMART_HOME, ShellRoute.PROACTIVE
            ),
            "Security" to listOf(
                ShellRoute.SECURITY, ShellRoute.VISION_SECURITY, ShellRoute.SECURITY_SESSIONS
            ),
            "Diagnostics" to listOf(
                ShellRoute.DIAGNOSTICS, ShellRoute.AI, ShellRoute.SERVICE_STATUS, ShellRoute.SYNC
            ),
            "Settings" to listOf(ShellRoute.SETTINGS),
        )
    }
}
